<div align="center">
  <img src="icon/meedow-speak-icon.png" width="120" alt="Meedow Speak icon">

  # Meedow Speak

  **Speak naturally. Keep your words on your phone.**

  Offline English and Mandarin dictation for Android, with a floating microphone and local AI tools.

  [Features](#what-it-can-do) · [Getting started](#getting-started) · [How it works](#how-it-works) · [Build](#build-from-source) · [References](REFERENCES.md)
</div>

## What it can do

- **Dictate where you type.** Open a supported text field and use the floating microphone. Live drafts appear in compatible editors, followed by a final, locally proofread result.
- **Speak at your own volume.** Normal speech and whispers use the same recognition flow. Results depend on the microphone, environment and speaker.
- **Write in English or Mandarin.** Choose automatic language detection or a single language, and switch between Simplified and Taiwan Traditional Chinese.
- **Keep useful words close.** Add vocabulary and corrections, review history, and use local AI to proofread, summarize or reshape text.
- **Work with audio files.** Transcribe recordings, group speakers and export meeting transcripts in several formats.
- **Fit into Android.** Use the floating microphone, voice keyboard, Quick Settings tile or supported system text and speech actions.

## Getting started

Signed arm64 releases are published on the [Releases page](https://github.com/yuuryou/meedow-speak/releases). The current source is **0.2.10**. Install only a signed release from a source you trust.

The app targets Android 9 or newer. Release builds are designed for **arm64** devices. During setup, grant microphone access and enable the overlay and accessibility service if you want to dictate into other apps. The app uses accessibility access to identify the active field and check the text it inserts. Password and other protected fields are excluded.

Open the keyboard in a supported text field, then hold the microphone while speaking and release to finish. After five seconds of inactivity, the microphone shrinks to a dot. Tap it to expand, or drag it down to dismiss it for the current session. Some apps do not expose enough editor information for live insertion.

## How it works

Speech recognition runs on the device using Whisper Large V3 Turbo through sherpa-onnx. The app includes a Qualcomm QNN path for compatible Snapdragon 8 Gen 3 hardware and a CPU fallback. Actual accelerator use, speed and accuracy depend on the phone and model runtime.

A local Qwen2.5 model can proofread dictated text and power optional writing tools. Its approximately **1.12 GB** download starts on an unmetered connection. Basic cleanup remains available while the model is unavailable. Audio and transcripts are processed locally. Model downloads require internet access, and sharing or exporting content is initiated by the user. Review AI edits before sending, especially names, numbers and important details.

Optional voice activity detection and noise reduction models can be downloaded in settings. Device heat can affect which processing runs. See [References](REFERENCES.md) for upstream models, libraries, papers, licenses and pinned sources.

## Screenshots

These Android 15 emulator images show an **earlier version**. The current settings screen and controls may look different.

| Settings | Live dictation | Idle microphone | Keyboard dismissed |
| --- | --- | --- | --- |
| ![Dictation settings](docs/screenshots/settings.jpg) | ![Live text in an editor with the expanded microphone](docs/screenshots/expanded.jpg) | ![Microphone shrunk to a dot](docs/screenshots/idle.jpg) | ![Editor after the keyboard and microphone disappear](docs/screenshots/hidden.jpg) |

## Build from source

The project uses Android SDK 36, Android Gradle Plugin 8.13.2, Gradle 8.13 and Java 21. The unified release workflow also uses Android NDK 28.2.13676358, CMake 3.22.1 and the Rust Android target. Model assets and native runtimes are fetched and verified by the project scripts.

```bash
git clone https://github.com/yuuryou/meedow-speak.git
cd meedow-speak
./gradlew testDebugUnitTest
./gradlew :app:assembleDebug
```

These commands require a configured Android SDK and Java environment. See [scripts/fetch-models](scripts/fetch-models) for model inputs and the [Unified Turbo workflow](.github/workflows/turbo.yml) for the complete arm64 release build. Release signing requires a matching private signing key stored outside Git.

## Built with

| Technology | Role |
| --- | --- |
| [Whisper](https://github.com/openai/whisper) and [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) | Speech recognition and Android inference |
| [ONNX Runtime](https://onnxruntime.ai/) and [Qualcomm AI Hub](https://aihub.qualcomm.com/models/whisper_large_v3_turbo_quantized) | Model execution and the supported Qualcomm acceleration path |
| [Qwen2.5](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF) and [llama.cpp](https://github.com/ggml-org/llama.cpp) | Local proofreading and writing tools |
| [Silero VAD](https://github.com/snakers4/silero-vad), [TEN VAD](https://github.com/TEN-framework/ten-vad) and speech-enhancement models | Speech detection and optional noise reduction |
| [3D-Speaker](https://github.com/modelscope/3D-Speaker) and [CAM++](https://arxiv.org/abs/2303.00332) | Speaker embeddings for optional speaker features |
| [Rust](https://www.rust-lang.org/), [Android SDK and NDK](https://developer.android.com/) | Native audio processing and Android integration |
| [OpenAI Codex](https://openai.com/codex/) and [Google Antigravity](https://antigravity.google/) | Development assistance |

## License

The project is available under the [MIT License](LICENSE). Models and third-party dependencies have their own licenses and notices. See [References](REFERENCES.md) and the app's Licenses screen.

## Meedow Speak 0.2.10

One signed arm64 APK, version code 24.

- Fix floating microphone bubble not appearing in WeChat (`com.tencent.mm`) and other custom composers by scanning application windows bottom-up for focused editors, accepting live `AccessibilityInputConnection` sessions with unreported (`-1, -1`) cursor offsets or transient `isVisibleToUser=false` states, and keeping active `inputOnly` sessions continuous while dictating.
- Fix real-time live text not appearing in empty or active text input boxes by removing the empty-`EditText` `ACTION_SET_SELECTION` blocker, replacing async selection-refresh races with ordered surrogate-safe `deleteSurroundingText` + `commitText` tail patches on `AccessibilityInputConnection`, bridging brief accessibility cache lag, and showing formatted live text in both the input box and the floating bubble panel.
- Improve real-time preview responsiveness with faster initial/adaptive `LiveWindow` cadence and 2-frame `AudioPump` jitter tolerance.

[APK checksum](builds/v0.2.10.sha256)

## Meedow Speak 0.2.9

One signed arm64 APK, version code 23.

- Fix instant launch crash on Android 11–16 caused by calling `Window.getInsetsController()` in `BaseActivity.onCreate()` before `setContentView()` initializes `DecorView`.
- Harden startup locale/theme overrides (`LocaleOverride`, `ThemeOverride`) and settings null/type safety.
- Guard null, index-bounds, lifecycle, SQLite, SAF stream, and missing-intent edge cases across dictation (`DictationService`, `VoiceKeyboard`, `DeliveryGuard`, `InlineDraft`, `TextSplice`), overlay (`BubbleService`), audio/transcription (`RecordingController`, `RecordingService`, `Meeting`), system integrations (`QuickDictationTileService`, `MeedowRecognitionService`), engine (`SpeechEngine`, `LocalCleanup`, `TranscriptPolisher`, `DictationRules`), and all Activities.
- Apply user microphone preference and media ducking during voiceprint enrollment.

[APK checksum](builds/v0.2.9.sha256)

## Meedow Speak 0.2.8

One signed arm64 APK, version code 22.

[APK checksum](builds/v0.2.8.sha256)

