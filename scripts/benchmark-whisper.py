"""Offline CPU decoder comparison. Use only local, consented 16 kHz PCM16 mono WAVs."""
import argparse
from pathlib import Path
import re
import time
import wave

import numpy as np
import sherpa_onnx


def distance(ref, hyp):
    row = list(range(len(hyp) + 1))
    for i, a in enumerate(ref, 1):
        prev, row = row, [i]
        for j, b in enumerate(hyp, 1):
            row.append(min(prev[j] + 1, row[-1] + 1, prev[j-1] + (a != b)))
    return row[-1]


def units(text, lang):
    words = re.findall(r"\w+", text.casefold())
    return words if lang == "en" else list("".join(words))


def evaluate(folder, model, manifest, threads):
    recognizer = sherpa_onnx.OfflineRecognizer.from_whisper(
        encoder=str(folder / f"{model}-encoder.int8.onnx"),
        decoder=str(folder / f"{model}-decoder.int8.onnx"),
        tokens=str(folder / "small-tokens.txt"), language="", num_threads=threads,
        tail_paddings=300)
    totals = {"en": [0, 0], "zh": [0, 0]}
    elapsed = duration = 0
    for line in manifest.read_text(encoding="utf8").splitlines():
        if not line.strip():
            continue
        filename, lang, reference = line.split("\t", 2)
        with wave.open(str(manifest.parent / filename)) as wav:
            if (wav.getframerate(), wav.getnchannels(), wav.getsampwidth()) != (16000, 1, 2):
                raise ValueError("Expected mono 16 kHz PCM16 audio")
            audio = np.frombuffer(wav.readframes(wav.getnframes()), dtype="<i2").astype("float32") / 32768
        if len(audio) > 18 * 16000:
            raise ValueError("Split clips at speech boundaries before benchmarking (18 s max)")
        stream = recognizer.create_stream()
        stream.set_option("language_candidates", "en,zh")
        stream.accept_waveform(16000, audio)
        start = time.perf_counter()
        recognizer.decode_stream(stream)
        elapsed += time.perf_counter() - start
        duration += len(audio) / 16000
        if reference:
            ref = units(reference, lang)
            totals[lang][0] += distance(ref, units(stream.result.text, lang))
            totals[lang][1] += len(ref)
        print(model, filename, stream.result.lang, round(elapsed, 3), "cumulative decode seconds")
    if duration:
        print(model, "real-time factor", round(elapsed / duration, 3))
    for lang, (errors, count) in totals.items():
        if count:
            print(model, "WER" if lang == "en" else "CER", f"{errors}/{count} = {errors/count:.2%}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("models", type=Path)
    parser.add_argument("manifest", type=Path, help="TSV: relative WAV path, en or zh, reference")
    parser.add_argument("--threads", type=int, default=2)
    args = parser.parse_args()
    for name in ("small", "turbo"):
        evaluate(args.models, name, args.manifest, args.threads)
