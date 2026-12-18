package com.example.voicemirror;

import android.content.Context;
import android.content.res.AssetManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.RecognitionListener;
import org.vosk.android.SpeechService;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * On-device English speech recognition via the bundled Vosk model.
 * Uses app-internal storage only. No network access is used.
 */
final class OfflineSpeechEngine {
    private static final String TAG = "OfflineSpeechEngine";
    private static final String ASSET_MODEL = "model-en-us";
    private static final String LOCAL_MODEL_DIR = "vosk-model-en-us";

    interface Callback {
        void onReady();

        void onError(String message);

        void onPartial(String text);

        void onFinal(String text);
    }

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Callback callback;

    private Model model;
    private SpeechService speechService;
    private boolean ready;
    private boolean listening;

    OfflineSpeechEngine(Context context, Callback callback) {
        this.appContext = context.getApplicationContext();
        this.callback = callback;
    }

    void prepare() {
        new Thread(() -> {
            try {
                File modelDir = syncModelToInternalStorage();
                Model loaded = new Model(modelDir.getAbsolutePath());
                model = loaded;
                ready = true;
                mainHandler.post(callback::onReady);
            } catch (Exception e) {
                Log.e(TAG, "Failed to prepare offline model", e);
                String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }
        }, "vosk-model-prepare").start();
    }

    boolean isReady() {
        return ready && model != null;
    }

    boolean isListening() {
        return listening;
    }

    void startListening() throws Exception {
        if (!isReady()) {
            throw new IllegalStateException("offline model not ready");
        }
        shutdownSpeechService();

        Recognizer recognizer = new Recognizer(model, 16000.0f);
        speechService = new SpeechService(recognizer, 16000.0f);
        listening = true;
        speechService.startListening(new RecognitionListener() {
            @Override
            public void onPartialResult(String hypothesis) {
                String text = extractText(hypothesis, "partial");
                if (text != null && !text.isEmpty()) {
                    mainHandler.post(() -> callback.onPartial(text));
                }
            }

            @Override
            public void onResult(String hypothesis) {
                String text = extractText(hypothesis, "text");
                if (text != null && !text.isEmpty()) {
                    mainHandler.post(() -> callback.onPartial(text));
                }
            }

            @Override
            public void onFinalResult(String hypothesis) {
                listening = false;
                String text = extractText(hypothesis, "text");
                mainHandler.post(() -> callback.onFinal(text == null ? "" : text));
            }

            @Override
            public void onError(Exception exception) {
                listening = false;
                String message = exception.getMessage() == null
                        ? "recognition failed"
                        : exception.getMessage();
                mainHandler.post(() -> callback.onError(message));
            }

            @Override
            public void onTimeout() {
                listening = false;
                mainHandler.post(() -> callback.onFinal(""));
            }
        });
    }

    void stopListening() {
        if (speechService != null) {
            speechService.stop();
        }
        listening = false;
    }

    /**
     * Offline recognition from a local WAV file (16-bit PCM mono/stereo).
     * Used for emulator/device testing when live mic audio is unavailable.
     */
    void recognizeWavFile(File wavFile) {
        if (!isReady()) {
            mainHandler.post(() -> callback.onError("offline model not ready"));
            return;
        }
        if (wavFile == null || !wavFile.isFile()) {
            mainHandler.post(() -> callback.onError("wav file missing"));
            return;
        }

        shutdownSpeechService();
        listening = true;

        new Thread(() -> {
            Recognizer recognizer = null;
            try {
                WavData wav = readPcmWav(wavFile);
                float sampleRate = wav.sampleRate;
                recognizer = new Recognizer(model, sampleRate);

                byte[] chunk = new byte[4096];
                int offset = 0;
                while (offset < wav.pcm.length) {
                    int len = Math.min(chunk.length, wav.pcm.length - offset);
                    System.arraycopy(wav.pcm, offset, chunk, 0, len);
                    offset += len;
                    if (recognizer.acceptWaveForm(chunk, len)) {
                        String text = extractText(recognizer.getResult(), "text");
                        if (text != null && !text.isEmpty()) {
                            mainHandler.post(() -> callback.onPartial(text));
                        }
                    } else {
                        String partial = extractText(recognizer.getPartialResult(), "partial");
                        if (partial != null && !partial.isEmpty()) {
                            mainHandler.post(() -> callback.onPartial(partial));
                        }
                    }
                }

                String finalText = extractText(recognizer.getFinalResult(), "text");
                final String result = finalText == null ? "" : finalText.trim();
                listening = false;
                mainHandler.post(() -> callback.onFinal(result));
            } catch (Exception e) {
                Log.e(TAG, "WAV recognition failed", e);
                listening = false;
                String message = e.getMessage() == null ? "recognition failed" : e.getMessage();
                mainHandler.post(() -> callback.onError(message));
            } finally {
                if (recognizer != null) {
                    recognizer.close();
                }
            }
        }, "vosk-wav-recognize").start();
    }

    void release() {
        shutdownSpeechService();
        if (model != null) {
            model.close();
            model = null;
        }
        ready = false;
    }

    private void shutdownSpeechService() {
        if (speechService != null) {
            speechService.stop();
            speechService.shutdown();
            speechService = null;
        }
        listening = false;
    }

    private File syncModelToInternalStorage() throws IOException {
        File modelDir = new File(appContext.getFilesDir(), LOCAL_MODEL_DIR);
        File marker = new File(modelDir, "am/final.mdl");
        if (marker.exists() && marker.length() > 0) {
            return modelDir;
        }
        if (modelDir.exists()) {
            deleteRecursive(modelDir);
        }
        if (!modelDir.mkdirs() && !modelDir.isDirectory()) {
            throw new IOException("cannot create model directory");
        }
        copyAssetDir(appContext.getAssets(), ASSET_MODEL, modelDir);
        if (!marker.exists()) {
            throw new IOException("model files missing after copy");
        }
        return modelDir;
    }

    private static void copyAssetDir(AssetManager assets, String assetPath, File outDir)
            throws IOException {
        String[] children = assets.list(assetPath);
        if (children == null) {
            throw new IOException("missing asset path: " + assetPath);
        }
        if (children.length == 0) {
            // File asset.
            copyAssetFile(assets, assetPath, outDir);
            return;
        }
        if (!outDir.exists() && !outDir.mkdirs()) {
            throw new IOException("cannot create directory: " + outDir);
        }
        for (String child : children) {
            String childAssetPath = assetPath + "/" + child;
            String[] grandChildren = assets.list(childAssetPath);
            if (grandChildren != null && grandChildren.length > 0) {
                copyAssetDir(assets, childAssetPath, new File(outDir, child));
            } else {
                copyAssetFile(assets, childAssetPath, new File(outDir, child));
            }
        }
    }

    private static void copyAssetFile(AssetManager assets, String assetPath, File outFile)
            throws IOException {
        File parent = outFile.getParentFile();
        if (parent != null && !parent.exists() && !parent.mkdirs()) {
            throw new IOException("cannot create parent for " + outFile);
        }
        try (InputStream in = assets.open(assetPath);
             OutputStream out = new FileOutputStream(outFile)) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            out.flush();
        }
    }

    private static void deleteRecursive(File file) {
        File[] children = file.listFiles();
        if (children != null) {
            for (File child : children) {
                deleteRecursive(child);
            }
        }
        //noinspection ResultOfMethodCallIgnored
        file.delete();
    }

    private static String extractText(String hypothesis, String key) {
        if (hypothesis == null || hypothesis.isEmpty()) {
            return "";
        }
        try {
            JSONObject json = new JSONObject(hypothesis);
            return json.optString(key, "").trim();
        } catch (Exception ignored) {
            return hypothesis.trim();
        }
    }

    private static final class WavData {
        final int sampleRate;
        final byte[] pcm;

        WavData(int sampleRate, byte[] pcm) {
            this.sampleRate = sampleRate;
            this.pcm = pcm;
        }
    }

    private static WavData readPcmWav(File wavFile) throws IOException {
        byte[] all;
        try (InputStream in = new FileInputStream(wavFile);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            all = out.toByteArray();
        }
        if (all.length < 44) {
            throw new IOException("wav too small");
        }

        ByteBuffer header = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        byte[] riff = new byte[4];
        header.get(riff);
        if (!"RIFF".equals(new String(riff, 0, 4))) {
            throw new IOException("not a RIFF wav");
        }
        header.getInt(); // file size
        byte[] wave = new byte[4];
        header.get(wave);
        if (!"WAVE".equals(new String(wave, 0, 4))) {
            throw new IOException("not a WAVE file");
        }

        int channels = 0;
        int sampleRate = 0;
        int bitsPerSample = 0;
        int dataOffset = -1;
        int dataSize = 0;

        while (header.remaining() >= 8) {
            byte[] chunkIdBytes = new byte[4];
            header.get(chunkIdBytes);
            String chunkId = new String(chunkIdBytes, 0, 4);
            int chunkSize = header.getInt();
            int chunkStart = header.position();
            if ("fmt ".equals(chunkId)) {
                int audioFormat = header.getShort() & 0xffff;
                channels = header.getShort() & 0xffff;
                sampleRate = header.getInt();
                header.getInt(); // byte rate
                header.getShort(); // block align
                bitsPerSample = header.getShort() & 0xffff;
                if (audioFormat != 1) {
                    throw new IOException("only PCM wav supported");
                }
            } else if ("data".equals(chunkId)) {
                dataOffset = chunkStart;
                dataSize = chunkSize;
                break;
            }
            int next = chunkStart + chunkSize + (chunkSize & 1);
            if (next > all.length) {
                break;
            }
            header.position(next);
        }

        if (dataOffset < 0 || sampleRate <= 0 || channels <= 0 || bitsPerSample != 16) {
            throw new IOException("unsupported wav format");
        }
        int end = Math.min(all.length, dataOffset + dataSize);
        byte[] raw = new byte[end - dataOffset];
        System.arraycopy(all, dataOffset, raw, 0, raw.length);

        if (channels == 1) {
            return new WavData(sampleRate, raw);
        }
        if (channels != 2) {
            throw new IOException("unsupported channel count: " + channels);
        }

        // Downmix stereo → mono for Vosk.
        byte[] mono = new byte[raw.length / 2];
        ByteBuffer stereo = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer out = ByteBuffer.wrap(mono).order(ByteOrder.LITTLE_ENDIAN);
        while (stereo.remaining() >= 4) {
            int left = stereo.getShort();
            int right = stereo.getShort();
            out.putShort((short) ((left + right) / 2));
        }
        return new WavData(sampleRate, mono);
    }
}
