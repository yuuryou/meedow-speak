# References

This document identifies upstream technologies and assets used by the current source tree. Exact URLs and integrity hashes for build inputs are maintained in the linked scripts. Bundled third-party license notices are in `app/src/main/assets/licenses/` and the app's Licenses screen. Consult those notices and upstream licenses for redistribution terms.

## Speech and audio

- [Whisper](https://github.com/openai/whisper) and [Whisper paper](https://arxiv.org/abs/2212.04356) describe the speech recognition architecture. CPU fallback uses the [sherpa-onnx Whisper Turbo ONNX models](https://huggingface.co/csukuangfj/sherpa-onnx-whisper-turbo), pinned in [`scripts/fetch-models`](scripts/fetch-models).
- [sherpa-onnx 2.0.3](https://github.com/k2-fsa/sherpa-onnx/tree/v2.0.3) supplies speech recognition and Android integration. The Qualcomm build applies project-specific patches in [`scripts/build-qnn-runtime`](scripts/build-qnn-runtime) and [`scripts/patch-qnn-turbo.py`](scripts/patch-qnn-turbo.py).
- [ONNX Runtime](https://github.com/microsoft/onnxruntime) executes ONNX models. The accelerated build uses the Android runtime package specified in the QNN build script.
- [Silero VAD](https://github.com/snakers4/silero-vad) detects speech activity. The exact ONNX asset and hash are listed in [`scripts/fetch-models`](scripts/fetch-models).
- [TEN VAD](https://github.com/TEN-framework/ten-vad) is an optional speech activity detector. The pinned ONNX asset is listed in [`ModelRepository.java`](engine/src/main/java/app/meedow/stt/engine/ModelRepository.java).
- Optional GTCRN and DPDFNet speech-enhancement ONNX assets are distributed through [sherpa-onnx releases](https://github.com/k2-fsa/sherpa-onnx/releases). Their exact filenames, source URLs and SHA-256 hashes are in `ModelRepository.java`.
- [3D-Speaker](https://github.com/modelscope/3D-Speaker) and [CAM++](https://arxiv.org/abs/2303.00332) provide the basis for the speaker embedding model. The [ONNX asset](https://huggingface.co/csukuangfj/speaker-embedding-models) and its fallback source are identified in `ModelRepository` and `scripts/fetch-models`.
- [Qualcomm AI Hub Whisper Large v3 Turbo Quantized](https://aihub.qualcomm.com/models/whisper_large_v3_turbo_quantized) supplies the Snapdragon 8 Gen 3 QNN context binaries. The [Qualcomm AI Engine Direct runtime package](https://repo.maven.apache.org/maven2/com/qualcomm/qti/qnn-runtime/2.50.0/) and QNN toolkit versions are pinned in `scripts/build-qnn-runtime`. Acceleration depends on device and runtime support.
- [Rust](https://www.rust-lang.org/) and the [Android NDK](https://developer.android.com/ndk) build the project's native quiet-input processing. See [`scripts/build-quiet`](scripts/build-quiet).

## Local language processing

- [Qwen2.5-1.5B-Instruct-GGUF](https://huggingface.co/Qwen/Qwen2.5-1.5B-Instruct-GGUF), Q4_K_M, is downloaded for local proofreading and summaries. Its revision and checksum are pinned in [`LocalCleanup.java`](engine/src/main/java/app/meedow/stt/engine/LocalCleanup.java).
- [llama.cpp b6300](https://github.com/ggml-org/llama.cpp/tree/b6300) runs the local language model. [`scripts/build-cleanup`](scripts/build-cleanup) pins its source archive and hash.
- [opencc4j 1.14.0](https://github.com/houbb/opencc4j) supports Chinese script conversion in applicable paths.

## Platform and build tools

- [Android SDK](https://developer.android.com/), including accessibility services, input methods, DownloadManager and overlay windows.
- [Android Gradle Plugin 8.13.2](https://developer.android.com/build/releases/past-releases/agp-8-13-0-release-notes), [Gradle 8.13](https://docs.gradle.org/8.13/release-notes.html), [Kotlin standard library 2.2.21](https://kotlinlang.org/) and [CMake](https://cmake.org/). Build configuration and pinned tool versions are in the Gradle files and [Unified Turbo workflow](.github/workflows/turbo.yml).
- [GitHub Actions](https://docs.github.com/en/actions) provides the release build workflow.

## Evaluation material

- [`scripts/benchmark-quiet.py`](scripts/benchmark-quiet.py) references the [whisperedAudio benchmark dataset](https://huggingface.co/datasets/Malfaro43/whisperedAudio-benchmark), pinned to a dataset revision. Dataset results do not establish performance on every device or speaker.

These references document identifiable inputs in the repository. They do not claim that every upstream paper or external source consulted during development has been retained.

## Development tools

- [OpenAI Codex](https://openai.com/codex/) was used to assist with development.
- [Google Antigravity](https://antigravity.google/) was used to assist with development.
