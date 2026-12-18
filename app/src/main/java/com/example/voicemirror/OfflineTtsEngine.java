package com.example.voicemirror;

import android.content.Context;
import android.content.res.AssetManager;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.File;

/**
 * Bundled neural English TTS (Piper via sherpa-onnx). No system TTS required.
 */
final class OfflineTtsEngine {
    private static final String TAG = "OfflineTtsEngine";

    interface Callback {
        void onReady();

        void onError(String message);

        void onSpeakStarted();

        void onSpeakFinished();
    }

    private final Context appContext;
    private final AssetManager assets;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Callback callback;

    private OfflineTts femaleTts;
    private OfflineTts maleTts;
    private AudioTrack audioTrack;
    private Thread speakThread;
    private volatile boolean ready;
    private volatile boolean speaking;
    private volatile boolean stopRequested;

    OfflineTtsEngine(Context context, Callback callback) {
        this.appContext = context.getApplicationContext();
        this.assets = appContext.getAssets();
        this.callback = callback;
    }

    void prepare() {
        new Thread(() -> {
            try {
                // sherpa-onnx requires espeak-ng-data as a real filesystem path.
                File espeakDir = AssetCopier.syncDir(appContext, "tts/espeak-ng-data", "tts-espeak-ng-data");
                String dataDir = espeakDir.getAbsolutePath();

                femaleTts = createTts(
                        "tts/amy/en_US-amy-low.onnx",
                        "tts/amy/tokens.txt",
                        dataDir
                );
                maleTts = createTts(
                        "tts/norman/en_US-norman-medium.onnx",
                        "tts/norman/tokens.txt",
                        dataDir
                );
                ready = true;
                mainHandler.post(callback::onReady);
            } catch (Throwable t) {
                Log.e(TAG, "Failed to init bundled TTS", t);
                String message = t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        }, "bundled-tts-prepare").start();
    }

    boolean isReady() {
        return ready && femaleTts != null && maleTts != null;
    }

    boolean isSpeaking() {
        return speaking;
    }

    void speak(String text, VoiceType voiceType) {
        if (!isReady()) {
            callback.onError("tts not ready");
            return;
        }
        if (text == null || text.trim().isEmpty()) {
            return;
        }

        stop();
        stopRequested = false;
        speaking = true;
        mainHandler.post(callback::onSpeakStarted);

        final String utterance = text.trim();
        final VoiceType type = voiceType == null ? VoiceType.FEMALE : voiceType;

        speakThread = new Thread(() -> {
            try {
                OfflineTts engine = type.useFemaleModel ? femaleTts : maleTts;
                GeneratedAudio audio = engine.generate(utterance, 0, type.speechSpeed);
                if (stopRequested) {
                    return;
                }
                if (audio == null || audio.getSamples() == null || audio.getSamples().length == 0) {
                    throw new IllegalStateException("empty audio");
                }
                Log.i(TAG, "Generated " + audio.getSamples().length + " samples at "
                        + audio.getSampleRate() + " Hz for voice " + type.name());
                try {
                    String outPath = new File(appContext.getCacheDir(), "last-native-voice.wav").getAbsolutePath();
                    boolean saved = audio.save(outPath);
                    Log.i(TAG, "Saved synthesis wav=" + saved + " path=" + outPath);
                } catch (Exception saveError) {
                    Log.w(TAG, "Could not save wav", saveError);
                }
                playSamples(audio.getSamples(), audio.getSampleRate());
            } catch (Throwable t) {
                Log.e(TAG, "Speak failed", t);
                String message = t.getMessage() == null ? "speak failed" : t.getMessage();
                mainHandler.post(() -> callback.onError(message));
            } finally {
                speaking = false;
                mainHandler.post(callback::onSpeakFinished);
            }
        }, "bundled-tts-speak");
        speakThread.start();
    }

    void stop() {
        stopRequested = true;
        AudioTrack track = audioTrack;
        if (track != null) {
            try {
                track.pause();
            } catch (Exception ignored) {
            }
            try {
                track.flush();
            } catch (Exception ignored) {
            }
            try {
                track.stop();
            } catch (Exception ignored) {
            }
            try {
                track.release();
            } catch (Exception ignored) {
            }
            audioTrack = null;
        }
        Thread thread = speakThread;
        if (thread != null) {
            try {
                thread.join(250);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        speaking = false;
    }

    void release() {
        stop();
        if (femaleTts != null) {
            femaleTts.release();
            femaleTts = null;
        }
        if (maleTts != null) {
            maleTts.release();
            maleTts = null;
        }
        ready = false;
    }

    private OfflineTts createTts(String modelPath, String tokensPath, String dataDir) {
        OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig(
                modelPath,
                "",
                tokensPath,
                dataDir,
                "",
                0.667f,
                0.8f,
                1.0f
        );

        OfflineTtsModelConfig modelConfig = new OfflineTtsModelConfig();
        modelConfig.setVits(vits);
        modelConfig.setNumThreads(2);
        modelConfig.setDebug(false);
        modelConfig.setProvider("cpu");

        OfflineTtsConfig config = new OfflineTtsConfig();
        config.setModel(modelConfig);
        config.setMaxNumSentences(2);
        config.setSilenceScale(0.2f);

        return new OfflineTts(assets, config);
    }

    private void playSamples(float[] samples, int sampleRate) {
        int channelConfig = AudioFormat.CHANNEL_OUT_MONO;
        int audioFormat = AudioFormat.ENCODING_PCM_16BIT;
        int minBuf = AudioTrack.getMinBufferSize(sampleRate, channelConfig, audioFormat);
        int bufferSize = Math.max(minBuf, sampleRate);

        AudioTrack track = new AudioTrack(
                new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                new AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(audioFormat)
                        .setChannelMask(channelConfig)
                        .build(),
                bufferSize,
                AudioTrack.MODE_STREAM,
                AudioManager.AUDIO_SESSION_ID_GENERATE
        );
        audioTrack = track;
        track.play();

        short[] pcm = new short[1024];
        int index = 0;
        while (index < samples.length && !stopRequested) {
            int count = Math.min(pcm.length, samples.length - index);
            for (int i = 0; i < count; i++) {
                float sample = samples[index + i];
                if (sample > 1f) {
                    sample = 1f;
                } else if (sample < -1f) {
                    sample = -1f;
                }
                pcm[i] = (short) (sample * 32767f);
            }
            track.write(pcm, 0, count);
            index += count;
        }

        if (!stopRequested) {
            try {
                Thread.sleep(120);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        try {
            track.stop();
        } catch (Exception ignored) {
        }
        track.release();
        if (audioTrack == track) {
            audioTrack = null;
        }
    }
}
