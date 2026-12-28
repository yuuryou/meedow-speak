"""Host test of the patched decode loop with deterministic graph outputs, no DSP required."""
import os
from pathlib import Path
import subprocess
import tempfile

root = Path(os.environ["MEEDOW_CACHE"]) / "tmp/qnn/sherpa-onnx-2.0.3"
source = (root / "sherpa-onnx/csrc/qnn/offline-whisper-model-qnn.cc").read_text()


def method(signature):
    start = source.index(signature)
    return source[start:source.index("\n  }", start) + 4]


# Compile the actual Run and DetectLanguage methods against tiny fake graph operations.
harness = r"""
#include <algorithm>
#include <cassert>
#include <cstdint>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>
#define SHERPA_ONNX_LOGE(...) ((void)0)

struct OfflineWhisperDecoderResult {
  std::vector<int> tokens;
  std::string lang;
};

struct TestDecoder {
  mutable std::mutex mutex_;
  struct Config {
    struct Whisper { std::string task = "transcribe"; } whisper;
    bool debug = false;
  } config_;
  int feat_dim_=1, num_frames_=3000, mask_size_=448, n_text_layer_=1;
  int self_kv_size_=448, model_type_=0, translate_=5, eot_=0;
  std::vector<int> encoder_cross_k_{1}, encoder_cross_v_{2};
  std::vector<int> decoder_cross_k_{1}, decoder_cross_v_{2};
  std::vector<int> sot_sequence_{1,2,3,4};
  mutable std::vector<int> prompt;
  mutable int staged=0;
  bool runaway=false;
  static bool IsMultilingual(int) { return true; }
  static int GetWhisperLanguageTokenId(std::string s) { return s=="en" ? 2 : s=="zh" ? 3 : -1; }
  static std::string GetWhisperLanguageCode(int id) { return id==2 ? "en" : "zh"; }
  static int MaxElementIndex(float *p, int n) { return std::max_element(p,p+n)-p; }
  void RunEncoder(const std::vector<float>&) const { prompt.clear(); staged=0; }
  void StageCross(int from,int to) const { assert(from==to); ++staged; }
  void UpdateSelfKvCache(float *cache,int index) const { cache[index]=1; }
  std::vector<float> RunDecoder(int token,int offset,float *cache,
                                const std::vector<int>& mask) const {
    assert(staged==2 && offset==int(prompt.size()));
    for(int i=0;i<offset;++i) assert(cache[i]==1 && mask[i]==0);
    prompt.push_back(token);
    // Highest score is outside the allowed languages. Mandarin beats English.
    if(offset==0) return {0,0,1,2,8};
    return offset<6 || runaway ? std::vector<float>{0,0,0,0,1}
                               : std::vector<float>{1,0,0,0,0};
  }
""" + method("  OfflineWhisperDecoderResult Run(") + method("  int32_t DetectLanguage(") + r"""
};

int main() {
  TestDecoder d;
  auto result = d.Run(std::vector<float>(30), "", 6);
  assert(result.lang=="zh" && result.tokens.size()==3 && d.prompt[1]==3);
  for(std::string lang : {"en","zh"}) {
    result = d.Run(std::vector<float>(50),lang,6);
    assert(result.lang==lang && d.prompt[1]==d.GetWhisperLanguageTokenId(lang));
    assert(result.tokens.size()==3 && d.staged==2);
  }
  try { d.Run(std::vector<float>(3001),"en",6); assert(false); }
  catch(const std::runtime_error&) {}
  d.runaway=true;
  try { d.Run(std::vector<float>(30),"zh",6); assert(false); }
  catch(const std::runtime_error&) {}
}
"""
with tempfile.TemporaryDirectory() as folder:
    executable = str(Path(folder) / "test")
    subprocess.run([os.getenv("CXX", "c++"), "-std=c++17", "-x", "c++", "-", "-o", executable],
                   input=harness, text=True, check=True)
    subprocess.run([executable], check=True)
print("QNN decoder control flow passed with simulated graph outputs")
