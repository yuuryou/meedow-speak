# Meedow Speak

On-device English and Mandarin dictation for Android. Install the single signed arm64 APK from Releases. Verify its SHA-256 against the matching record in `builds/`.

Enable microphone, overlay and accessibility access in Setup. Focus an eligible text field and hold the floating microphone to dictate. Release to finish. Tap the dot to expand after five idle seconds. Drag down to dismiss for this visit. Protected fields are excluded.

Normal and whispered speech share one engine. Live drafts appear in compatible editors. A 1.12 GB proofreading model downloads on an unmetered connection. Check Settings → Text and vocabulary for progress. Review AI edits before sending.

The Unified Turbo workflow builds the native recognition, audio and proofreading runtimes and runs release tests. Signing material stays outside Git.

Licensed under the [MIT License](LICENSE). See [References](REFERENCES.md) for models, libraries, papers and build tools.

## Screenshots

Android 15 emulator screenshots from an earlier release show the settings and floating microphone. The current release may differ.

| Settings | Live dictation | Idle microphone | Keyboard dismissed |
| --- | --- | --- | --- |
| ![Dictation settings](docs/screenshots/settings.jpg) | ![Live text in an editor with the expanded microphone](docs/screenshots/expanded.jpg) | ![Microphone shrunk to a dot](docs/screenshots/idle.jpg) | ![Editor after the keyboard and microphone disappear](docs/screenshots/hidden.jpg) |

## Meedow Speak 0.2.8

One arm64 APK, version code 22. Source is ready and awaiting release signing via GitHub Actions (no unsigned or debug APK is published to Releases).

Package ID · `app.meedow.speak` (installs side-by-side alongside legacy `app.meedow.stt` installations)

Release certificate SHA-256 · `ed5155bd1613357706a0dca72715153e60d3e0cd1e9ab87fcfd7e590eb8e2c13`

- **Native DSP & Qwen2.5 KV-cache performance:** Added an adaptive 4-stage Rust audio conditioner (`quiet_frame_adaptive`: 120 Hz Butterworth HPF, whisper +2.5 dB presence shelf, adaptive minimum-statistics noise floor tracker, soft-knee `tanh` limiter) with automatic fallback to `quiet_frame`. Upgraded `cleanup.cpp` (`llama.cpp b6300`) with a persistent mmap model + `llama_context`, `flash_attn`, dynamic Android thread split, exact LCP KV-cache prefix reuse via `llama_memory_seq_rm`, and `onTrimMemory(TRIM_MEMORY_UI_HIDDEN)` context release.
- **Opt-in TEN-VAD, neural denoising & Whisper streaming polish:** Added SHA-256-pinned on-demand downloads in `ModelRepository` (using existing `sherpa-onnx 2.0.3` classes, zero new Gradle dependencies): `TEN-VAD` (332 KB, 16 ms frames), `GTCRN` (535 KB), and `DPDFNet` (8.8 MB), defaulting to `Silero` + `Off` and auto-skipping denoising under severe heat (`thermal >= 3`) or `DPDFNet` during previews. Added 80 ms leading/trailing silence padding for `< 1 s` clips, 500 ms preview floor when decoding runs `< 250 ms`, and token-normalized LocalAgreement-2.
- **Contextual biasing, per-app auto style & audio routing:** Added pure-Java `LexiconMatcher` (English phonetic skeleton + Damerau-Levenshtein + Han window matching) injecting up to 6 `[Terms: ...]` hints in the user payload to preserve system-prompt KV reuse with strict leak guards. Added opt-in `AppStyleResolver` (curated email/chat/notes presets + custom `package => style` rules using only `packageName`, never screen content), preferred microphone routing (`Auto` / `Phone` / `Bluetooth` / `Wired`), and media focus ducking/pausing (`Keep` / `Duck` / `Pause`).
- **Meeting transcription & Android voice integration:** Upgraded `Meeting` with running L2-normalized centroid speaker clustering, live 0–100% progress + streaming segments, one-tap Action Items, and `.txt` / `.md` / `.srt` / `.vtt` / `.json` SAF export. Added offline `MeedowRecognitionService` (`onCheckRecognitionSupport`, dynamic mic check, no clipboard access) and exported `QuickCaptureActivity` for `RecognizerIntent.ACTION_RECOGNIZE_SPEECH` with sanitized prompts and zero new permissions.

6 Rust unit tests (`quiet.rs`), `scripts/test-turbo.py`, and 145 local JVM tests passed (38 in `:engine`, 107 in `:app`, including EN/zh/zh-TW string and format-specifier parity). Debug APK compilation and `aapt2` badging verified (`package='app.meedow.speak'`, `versionCode='22'`, `versionName='0.2.8'`, `compileSdkVersion='36'`, unchanged 6-permission set). Physical-device checks remain unverified: arm64 `libcleanup.so` KV-cache speed/memory under thermal load, adaptive Rust whisper conditioning on real mics, on-demand `TEN-VAD`/`GTCRN`/`DPDFNet` download and CPU latency, Bluetooth/wired `setPreferredDevice` routing and audio-focus ducking, `MeedowRecognitionService` / `ACTION_RECOGNIZE_SPEECH` integration with third-party apps, per-app auto style switching, and Hexagon QNN runtime.
