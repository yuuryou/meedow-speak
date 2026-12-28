"""Score one local WAV on a connected Android debug build. No transcripts in output."""
import argparse
import shutil
import struct
import subprocess
import wave
from pathlib import Path


def fixture(path, reference, language):
    text = reference.read_text(encoding="utf-8").strip().encode("utf-8")
    if not 1 <= len(text) <= 8192:
        raise ValueError("Provide a UTF-8 reference containing 1 to 8192 bytes")
    with wave.open(str(path)) as audio:
        if (audio.getframerate(), audio.getnchannels(), audio.getsampwidth()) != (16000, 1, 2):
            raise ValueError("Use 16 kHz mono PCM16 WAV")
        count = audio.getnframes()
        if not 0 < count <= 18 * 16000:
            raise ValueError("Use a nonempty clip up to 18 seconds")
        pcm = audio.readframes(count)
    samples = struct.unpack(f"<{count}h", pcm)
    return struct.pack(">ii?", count, len(text), language == "zh") + text + struct.pack(f">{count}h", *samples)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("audio", type=Path)
    parser.add_argument("reference", type=Path)
    parser.add_argument("language", choices=["en", "zh"])
    args = parser.parse_args()
    data = fixture(args.audio, args.reference, args.language)
    adb = shutil.which("adb")
    if not adb:
        parser.error("Install Android platform-tools and put adb on PATH")
    package = "app.meedow.speak"
    target = "cache/meedow-benchmark.bin"
    try:
        # -T disables the pseudo-terminal so PCM bytes arrive unchanged.
        command = f"run-as {package} sh -c 'mkdir -p cache && cat > {target}'"
        subprocess.run([adb, "shell", "-T", command], input=data, check=True)
        output = subprocess.check_output([adb, "shell", "am", "instrument", "-w", "-r",
                                          package + ".test/app.meedow.stt.DeviceBenchmark"],
                                         text=True, timeout=300)
    finally:
        subprocess.run([adb, "shell", "run-as", package, "rm", "-f", target], check=True)
    metrics = {}
    for line in output.splitlines():
        if line.startswith("INSTRUMENTATION_RESULT: "):
            key, _, value = line.split(": ", 1)[1].partition("=")
            metrics[key] = value
    if "INSTRUMENTATION_CODE: -1" not in output:
        raise SystemExit("Benchmark failed. Check installation and device availability.")
    print("Model loading (ms)", metrics["load_ms"])
    for mode in ["auto", "locked"]:
        print(mode, metrics[mode + "_provider"], metrics[mode + "_ms"], "ms")
        if metrics[mode + "_has_text"] != "true":
            print("No transcript. This run cannot confirm NPU recognition.")
        n = int(metrics[mode + "_units"])
        for kind in ["raw", "clean"]:
            errors = int(metrics[mode + "_" + kind + "_errors"])
            if n:
                print(kind, "WER" if args.language == "en" else "CER", f"{errors}/{n} = {errors/n:.2%}")


if __name__ == "__main__":
    main()
