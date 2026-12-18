package com.example.voicemirror;

import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

public class MainActivity extends AppCompatActivity {
    private static final int REQUEST_RECORD_AUDIO = 1001;

    private LinearLayout micButton;
    private ImageView micIcon;
    private TextView micLabel;
    private TextView statusPill;
    private TextView hintText;
    private EditText transcriptInput;
    private TextView clearButton;
    private TextView outputText;
    private TextView voiceTag;
    private LinearLayout waveContainer;
    private MaterialButton playButton;

    private final Map<VoiceType, TextView> voiceChips = new HashMap<>();
    private VoiceType selectedVoice = VoiceType.CHILD;

    private OfflineSpeechEngine offlineSpeech;
    private OfflineTtsEngine offlineTts;
    private boolean sttReady;
    private boolean ttsReady;
    private boolean listening;
    private boolean speaking;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        bindViews();
        setupVoiceChips();
        setupListeners();
        setLoadingUi();
        updatePlayEnabled();

        offlineTts = new OfflineTtsEngine(this, new OfflineTtsEngine.Callback() {
            @Override
            public void onReady() {
                ttsReady = true;
                refreshReadyState();
            }

            @Override
            public void onError(String message) {
                if (!ttsReady) {
                    Toast.makeText(MainActivity.this, R.string.tts_init_error, Toast.LENGTH_LONG).show();
                    hintText.setText(R.string.tts_init_error);
                } else {
                    speaking = false;
                    setSpeakingUi(false);
                    Toast.makeText(MainActivity.this, R.string.tts_unavailable, Toast.LENGTH_SHORT).show();
                }
            }

            @Override
            public void onSpeakStarted() {
                speaking = true;
                setSpeakingUi(true);
            }

            @Override
            public void onSpeakFinished() {
                speaking = false;
                setSpeakingUi(false);
            }
        });
        offlineTts.prepare();

        offlineSpeech = new OfflineSpeechEngine(this, new OfflineSpeechEngine.Callback() {
            @Override
            public void onReady() {
                sttReady = true;
                refreshReadyState();
            }

            @Override
            public void onError(String message) {
                listening = false;
                setRecordingUi(false);
                if (!sttReady) {
                    Toast.makeText(MainActivity.this, R.string.speech_model_error, Toast.LENGTH_LONG).show();
                    hintText.setText(R.string.speech_model_error);
                    micButton.setEnabled(false);
                    micButton.setAlpha(0.45f);
                } else {
                    Toast.makeText(MainActivity.this, R.string.recognition_error, Toast.LENGTH_SHORT).show();
                    hintText.setText(R.string.hint_ready);
                }
            }

            @Override
            public void onPartial(String text) {
                if (text == null || text.isEmpty()) {
                    return;
                }
                applyRecognizedText(text, false);
            }

            @Override
            public void onFinal(String text) {
                listening = false;
                setRecordingUi(false);
                if (text == null || text.trim().isEmpty()) {
                    Toast.makeText(MainActivity.this, R.string.no_match, Toast.LENGTH_SHORT).show();
                    return;
                }
                applyRecognizedText(text.trim(), true);
            }
        });
        offlineSpeech.prepare();

        String prefill = getIntent().getStringExtra("prefill");
        if (prefill != null && !prefill.trim().isEmpty()) {
            applyRecognizedText(prefill.trim(), true);
        }
        pendingAutoplay = getIntent().getBooleanExtra("autoplay", false);
        pendingRecognizeWav = getIntent().getStringExtra("recognize_wav");
    }

    private boolean pendingAutoplay;
    private String pendingRecognizeWav;

    private void bindViews() {
        micButton = findViewById(R.id.micButton);
        micIcon = findViewById(R.id.micIcon);
        micLabel = findViewById(R.id.micLabel);
        statusPill = findViewById(R.id.statusPill);
        hintText = findViewById(R.id.hintText);
        transcriptInput = findViewById(R.id.transcriptInput);
        clearButton = findViewById(R.id.clearButton);
        outputText = findViewById(R.id.outputText);
        voiceTag = findViewById(R.id.voiceTag);
        waveContainer = findViewById(R.id.waveContainer);
        playButton = findViewById(R.id.playButton);

        voiceChips.put(VoiceType.CHILD, findViewById(R.id.voiceChild));
        voiceChips.put(VoiceType.TEEN, findViewById(R.id.voiceTeen));
        voiceChips.put(VoiceType.MALE, findViewById(R.id.voiceMale));
        voiceChips.put(VoiceType.FEMALE, findViewById(R.id.voiceFemale));
        voiceChips.put(VoiceType.ELDERLY, findViewById(R.id.voiceElderly));
    }

    private void setupVoiceChips() {
        for (Map.Entry<VoiceType, TextView> entry : voiceChips.entrySet()) {
            VoiceType type = entry.getKey();
            TextView chip = entry.getValue();
            chip.setOnClickListener(v -> selectVoice(type));
        }
        selectVoice(VoiceType.CHILD);
    }

    private void setupListeners() {
        micButton.setOnClickListener(v -> onMicClicked());
        clearButton.setOnClickListener(v -> clearTranscript());
        playButton.setOnClickListener(v -> onPlayClicked());

        transcriptInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                String text = s.toString().trim();
                if (text.isEmpty()) {
                    outputText.setText(R.string.output_placeholder);
                    outputText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.muted));
                } else {
                    outputText.setText(text);
                    outputText.setTextColor(ContextCompat.getColor(MainActivity.this, R.color.ink));
                }
                updatePlayEnabled();
            }
        });
    }

    private void setLoadingUi() {
        sttReady = false;
        ttsReady = false;
        statusPill.setText(R.string.status_loading);
        statusPill.setTextColor(ContextCompat.getColor(this, R.color.muted));
        statusPill.setBackgroundResource(R.drawable.bg_pill);
        micLabel.setText(R.string.preparing_offline);
        micLabel.setTextColor(ContextCompat.getColor(this, R.color.muted));
        hintText.setText(R.string.preparing_offline);
        micButton.setEnabled(false);
        micButton.setAlpha(0.45f);
    }

    private void refreshReadyState() {
        if (sttReady && ttsReady) {
            statusPill.setText(R.string.status_ready);
            statusPill.setTextColor(ContextCompat.getColor(this, R.color.ready));
            statusPill.setBackgroundResource(R.drawable.bg_pill);
            hintText.setText(R.string.hint_ready);
            micLabel.setText(R.string.tap_to_speak);
            micLabel.setTextColor(ContextCompat.getColor(this, R.color.ink));
            micButton.setEnabled(true);
            micButton.setAlpha(1f);
            updatePlayEnabled();
            if (pendingRecognizeWav != null && !pendingRecognizeWav.trim().isEmpty()) {
                String path = pendingRecognizeWav.trim();
                pendingRecognizeWav = null;
                startWavRecognition(path);
            } else if (pendingAutoplay) {
                pendingAutoplay = false;
                onPlayClicked();
            }
        } else {
            statusPill.setText(R.string.status_loading);
            statusPill.setTextColor(ContextCompat.getColor(this, R.color.muted));
            statusPill.setBackgroundResource(R.drawable.bg_pill);
            hintText.setText(R.string.preparing_offline);
        }
    }

    private void selectVoice(VoiceType type) {
        selectedVoice = type;
        voiceTag.setText(type.labelRes);

        for (Map.Entry<VoiceType, TextView> entry : voiceChips.entrySet()) {
            boolean selected = entry.getKey() == type;
            TextView chip = entry.getValue();
            chip.setBackgroundResource(selected ? R.drawable.bg_voice_selected : R.drawable.bg_voice_normal);
            chip.setTextColor(ContextCompat.getColor(this, selected ? R.color.accent_ink : R.color.ink));
        }
    }

    private void onMicClicked() {
        if (speaking && offlineTts != null) {
            offlineTts.stop();
            speaking = false;
            setSpeakingUi(false);
        }

        if (listening) {
            stopListening();
            return;
        }

        if (!hasMicPermission()) {
            ActivityCompat.requestPermissions(
                    this,
                    new String[]{Manifest.permission.RECORD_AUDIO},
                    REQUEST_RECORD_AUDIO
            );
            return;
        }

        startListening();
    }

    private boolean hasMicPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
    }

    private void startListening() {
        if (!sttReady || offlineSpeech == null || !offlineSpeech.isReady()) {
            Toast.makeText(this, R.string.speech_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            listening = true;
            setRecordingUi(true);
            offlineSpeech.startListening();
        } catch (Exception e) {
            listening = false;
            setRecordingUi(false);
            Toast.makeText(this, R.string.recognition_error, Toast.LENGTH_SHORT).show();
        }
    }

    private void startWavRecognition(String path) {
        if (!sttReady || offlineSpeech == null || !offlineSpeech.isReady()) {
            Toast.makeText(this, R.string.speech_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        File wav = new File(path);
        if (!wav.isFile()) {
            Toast.makeText(this, R.string.recognition_error, Toast.LENGTH_SHORT).show();
            hintText.setText("WAV missing: " + path);
            return;
        }
        if (speaking && offlineTts != null) {
            offlineTts.stop();
            speaking = false;
            setSpeakingUi(false);
        }
        listening = true;
        setRecordingUi(true);
        statusPill.setText(R.string.status_recording);
        hintText.setText("Recognizing from WAV…");
        offlineSpeech.recognizeWavFile(wav);
    }

    private void stopListening() {
        listening = false;
        if (offlineSpeech != null) {
            offlineSpeech.stopListening();
        }
        setRecordingUi(false);
        String text = transcriptInput.getText().toString().trim();
        if (!text.isEmpty()) {
            statusPill.setText(R.string.status_recognized);
            statusPill.setTextColor(ContextCompat.getColor(this, R.color.ready));
            statusPill.setBackgroundResource(R.drawable.bg_pill);
            hintText.setText(R.string.hint_edit);
        }
    }

    private void setRecordingUi(boolean recording) {
        micButton.setSelected(recording);
        micIcon.setImageResource(recording ? R.drawable.ic_mic_recording : R.drawable.ic_mic);
        micLabel.setText(recording ? R.string.tap_to_stop : R.string.tap_to_speak);
        micLabel.setTextColor(ContextCompat.getColor(this, recording ? R.color.danger : R.color.ink));
        statusPill.setText(recording ? R.string.status_recording : R.string.status_ready);
        statusPill.setTextColor(ContextCompat.getColor(this, recording ? R.color.danger : R.color.ready));
        statusPill.setBackgroundResource(recording ? R.drawable.bg_pill_recording : R.drawable.bg_pill);
        hintText.setText(recording ? R.string.hint_listening : R.string.hint_ready);
        updatePlayEnabled();
    }

    private void setSpeakingUi(boolean active) {
        waveContainer.setVisibility(active ? View.VISIBLE : View.INVISIBLE);
        playButton.setText(active ? R.string.stop_playback : R.string.play_native_voice);
        playButton.setIconResource(active ? R.drawable.ic_stop : R.drawable.ic_play);
        updatePlayEnabled();
    }

    private void applyRecognizedText(String text, boolean finalResult) {
        transcriptInput.setText(text);
        transcriptInput.setSelection(text.length());
        outputText.setText(text);
        outputText.setTextColor(ContextCompat.getColor(this, R.color.ink));
        if (finalResult) {
            statusPill.setText(R.string.status_recognized);
            statusPill.setTextColor(ContextCompat.getColor(this, R.color.ready));
            statusPill.setBackgroundResource(R.drawable.bg_pill);
            hintText.setText(R.string.hint_edit);
        }
        updatePlayEnabled();
    }

    private void clearTranscript() {
        if (speaking && offlineTts != null) {
            offlineTts.stop();
            speaking = false;
            setSpeakingUi(false);
        }
        transcriptInput.setText("");
        outputText.setText(R.string.output_placeholder);
        outputText.setTextColor(ContextCompat.getColor(this, R.color.muted));
        statusPill.setText((sttReady && ttsReady) ? R.string.status_ready : R.string.status_loading);
        statusPill.setTextColor(ContextCompat.getColor(this, (sttReady && ttsReady) ? R.color.ready : R.color.muted));
        statusPill.setBackgroundResource(R.drawable.bg_pill);
        hintText.setText((sttReady && ttsReady) ? R.string.hint_ready : R.string.preparing_offline);
        updatePlayEnabled();
    }

    private void onPlayClicked() {
        String text = transcriptInput.getText().toString().trim();
        if (text.isEmpty()) {
            Toast.makeText(this, R.string.empty_text, Toast.LENGTH_SHORT).show();
            return;
        }

        if (speaking) {
            if (offlineTts != null) {
                offlineTts.stop();
            }
            speaking = false;
            setSpeakingUi(false);
            return;
        }

        if (!ttsReady || offlineTts == null || !offlineTts.isReady()) {
            Toast.makeText(this, R.string.tts_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }

        outputText.setText(text);
        outputText.setTextColor(ContextCompat.getColor(this, R.color.ink));
        offlineTts.speak(text, selectedVoice);
    }

    private void updatePlayEnabled() {
        boolean hasText = transcriptInput.getText().toString().trim().length() > 0;
        playButton.setEnabled((hasText && ttsReady && !listening) || speaking);
        clearButton.setEnabled(hasText);
        clearButton.setAlpha(hasText ? 1f : 0.45f);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQUEST_RECORD_AUDIO) {
            return;
        }
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startListening();
        } else {
            Toast.makeText(this, R.string.permission_required, Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onDestroy() {
        if (offlineSpeech != null) {
            offlineSpeech.release();
            offlineSpeech = null;
        }
        if (offlineTts != null) {
            offlineTts.release();
            offlineTts = null;
        }
        super.onDestroy();
    }
}
