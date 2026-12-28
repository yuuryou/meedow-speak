"""Run from the repo root after fetch-models. Download only the pinned benchmark samples."""
import argparse, csv, ctypes, os, subprocess, runpy, io
import numpy as np
import sherpa_onnx as s
from scipy.signal import lfilter
from pathlib import Path

parser = argparse.ArgumentParser()
parser.add_argument("--split", choices=["initial", "holdout"], default="holdout")
split = slice(0,8) if parser.parse_args().split == "initial" else slice(8,24)

base = "https://huggingface.co/datasets/Malfaro43/whisperedAudio-benchmark/resolve/f39f747149951c55d401c25b1a68819f93295912/"
def fetch(path):
    return subprocess.check_output(["curl","-fsSL","--retry","3",base+path])

metrics = runpy.run_path("scripts/benchmark-whisper.py")
def words(text):
    return metrics["units"](text,"en")

models = Path(os.environ["MEEDOW_CACHE"])/"models"
quiet = ctypes.CDLL("./libquiet.so").quiet_frame
quiet.argtypes = [ctypes.c_void_p, ctypes.c_size_t, ctypes.c_float]
quiet.restype = ctypes.c_float
recognizer = s.OfflineRecognizer.from_whisper(
    encoder=str(models/"turbo-encoder.int8.onnx"), decoder=str(models/"turbo-decoder.int8.onnx"),
    tokens=str(models/"turbo-tokens.txt"),language="",num_threads=2,tail_paddings=300)

def decode(samples, enabled):
    config = s.VadModelConfig()
    vad = config.silero_vad
    vad.model = str(models/"silero_vad.onnx")
    vad.threshold = 0.32 if enabled else 0.45
    vad.min_silence_duration = 0.55
    vad.min_speech_duration = 0.30
    vad.max_speech_duration = 18
    detector = s.VoiceActivityDetector(config,buffer_size_in_seconds=30)
    frames = samples.copy().reshape(-1,512)
    if enabled:
        gain = 1.
        for frame in frames:
            gain = quiet(frame.ctypes.data,512,gain)
    x = lfilter([1,-1],[1,-0.995],frames.flatten()/32768.).clip(-1,1).astype('float32')
    for frame in x.reshape(-1,512):
        detector.accept_waveform(frame)
    detector.flush()
    result = []
    while not detector.empty():
        a = np.array(detector.front.samples,dtype='float32')
        detector.pop()
        a -= a.mean()
        if len(a)<4000 or np.mean(a*a)**0.5<0.004:
            continue
        peak = np.max(abs(a))
        if peak<0.35:
            a *= min(5,0.80/peak)
        st = recognizer.create_stream()
        st.set_option("language_candidates","en,zh")
        st.accept_waveform(16000,a)
        recognizer.decode_stream(st)
        result.extend(words(st.result.text))
    return result

rows = csv.DictReader(io.StringIO(fetch("benchmark.csv").decode()))
clips = []
for row in [r for r in rows if r["task"]=="2"][split]:
    data = subprocess.check_output(["ffmpeg","-loglevel","error","-i","pipe:0","-ac","1","-ar","16000","-f","s16le","pipe:1"],input=fetch(row["audio"]))
    a = np.frombuffer(data,dtype="<i2")
    clips.append((np.pad(a,(0,-len(a)%512)),words(row["text"])))
for gain in (1,0.03162278):
    for enabled in (False,True):
        errors = total = empty = 0
        for a,ref in clips:
            hyp = decode(np.rint(a*gain).astype('int16'),enabled)
            errors += metrics["distance"](ref,hyp)
            total += len(ref)
            empty += not hyp
        print("RESULT",gain,enabled,errors,total,empty,flush=True)
for enabled in (False,True):
    for level in (0,30,100):
        noise = np.random.default_rng(42).normal(0,level,512*150).astype('int16')
        print("NOISE",enabled,level,len(decode(noise,enabled)),flush=True)
