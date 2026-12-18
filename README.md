# VoiceMirror

Offline Android app (Java): capture speech → editable English script → mirror it back with a chosen speaker voice.

Same core logic as [Speech Synthesis](https://github.com/marktech0813/speech-synthesis) (Vosk STT + Piper/sherpa-onnx TTS), with a different light teal / lime editorial UI.

## Features

- Offline English speech recognition (bundled Vosk)
- Offline native TTS (Amy / Norman Piper voices via sherpa-onnx)
- Speaker types: Child, Teen, Male, Female, Elderly
- Editable script before playback
- Microphone permission only — no internet required

## Build

```bash
echo "sdk.dir=/path/to/Android/Sdk" > local.properties
./gradlew :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## License

MIT for app code. Third-party models/libraries keep their upstream licenses (Vosk, sherpa-onnx, Piper, eSpeak NG).
