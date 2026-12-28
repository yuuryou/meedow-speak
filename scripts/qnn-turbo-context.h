// Adapter for Qualcomm AI Hub's Snapdragon 8 Gen 3 Whisper Turbo context pair.
#ifndef MEEDOW_QNN_TURBO_CONTEXT_H_
#define MEEDOW_QNN_TURBO_CONTEXT_H_

#include <algorithm>
#include <array>
#include <stdexcept>
#include <string>
#include <vector>

#include "sherpa-onnx/csrc/offline-whisper-model.h"
#include "sherpa-onnx/csrc/qnn/qnn-model.h"

namespace sherpa_onnx {

class QualcommTurboContext {
 public:
  static constexpr int kMelBins = 128;
  static constexpr int kFrames = 3000;
  static constexpr int kCache = 200;

  QualcommTurboContext(const QnnModel &encoder, const QnnModel &decoder)
      : encoder_(encoder), decoder_(decoder) {
    Require(encoder_.TensorShape("input_features") ==
            std::vector<int32_t>{1, kMelBins, kFrames});
    Require(decoder_.TensorShape("attention_mask") ==
            std::vector<int32_t>{1, 1, 1, kCache});
    Require(decoder_.TensorShape("logits") ==
            std::vector<int32_t>{1, kVocab, 1, 1});
    for (int i = 0; i < 4; ++i) {
      for (const char *kind : {"k", "v"}) {
        const std::string base = std::string(kind) + "_cache_";
        const std::string layer = std::to_string(i);
        const std::string cross = base + "cross_" + layer;
        const std::string self = base + "self_" + layer;
        Require(encoder_.CanCopyQuantizedOutput(cross, decoder_, cross));
        Require(decoder_.CanCopyQuantizedOutput(self + "_out", decoder_,
                                                self + "_in"));
        caches_.push_back({cross, self + "_in", self + "_out"});
      }
    }
  }

  OfflineWhisperDecoderResult Run(const std::vector<float> &frames,
                                   const std::string &option) const {
    const auto sep = option.find(':');
    const auto language = option.substr(0, sep);
    const auto script = sep == std::string::npos ? "" : option.substr(sep + 1);
    OfflineWhisperDecoderResult result;
    if (frames.empty()) return result;
    Require(frames.size() % kMelBins == 0 && frames.size() <= kFrames * kMelBins);
    const int valid = frames.size() / kMelBins;
    if (valid == 0) return result;

    const auto maximum = *std::max_element(frames.begin(),
                                          frames.begin() + valid * kMelBins);
    const float silence = std::max(-1.5f, maximum - 2.0f);
    std::vector<float> mel(kFrames * kMelBins, silence);
    for (int t = 0; t < valid; ++t) {
      for (int c = 0; c < kMelBins; ++c) {
        mel[c * kFrames + t] = frames[t * kMelBins + c];
      }
    }
    Require(encoder_.SetInputTensorData("input_features", mel.data(), mel.size()));
    Require(encoder_.Run());
    for (const auto &cache : caches_) {
      Require(encoder_.CopyQuantizedOutput(cache.cross, decoder_, cache.cross));
      Require(decoder_.ZeroQuantizedInput(cache.self_in));
    }

    std::array<float, kCache> mask;
    mask.fill(-100.0f);
    auto decode = [&](int32_t token, int32_t position, bool read = true) {
      mask[kCache - 1 - position] = 0.0f;
      Require(decoder_.SetInputTensorData("input_ids", &token, 1));
      Require(decoder_.SetInputTensorData("position_ids", &position, 1));
      Require(decoder_.SetInputTensorData("attention_mask", mask.data(), mask.size()));
      Require(decoder_.Run());
      for (const auto &cache : caches_) {
        Require(decoder_.CopyQuantizedOutput(cache.self_out, decoder_, cache.self_in));
      }
      if (!read) return std::vector<float>{};
      auto logits = decoder_.GetOutputTensorData("logits");
      Require(logits.size() == kVocab);
      return logits;
    };

    constexpr int kSot = 50258, kEnglish = 50259, kMandarin = 50260;
    constexpr int kTranscribe = 50360, kNoTimestamps = 50364, kEot = 50257;
    auto first = decode(kSot, 0, language != "en" && language != "zh");
    const int language_token = language == "en" ? kEnglish
        : language == "zh" ? kMandarin
        : first[kEnglish] >= first[kMandarin] ? kEnglish : kMandarin;
    result.lang = language_token == kEnglish ? "en" : "zh";

    int pos = 1;
    if (language_token == kMandarin && (script == "tw" || script == "cn")) {
      for (const auto &cache : caches_) Require(decoder_.ZeroQuantizedInput(cache.self_in));
      mask.fill(-100.0f);
      pos = 0;
      // Whisper large-v3 previous context: 臺灣繁體中文。 or 简体中文。
      const std::vector<int> prompt = script == "tw"
          ? std::vector<int>{50362,6784,118,25157,23141,223,23987,5975,17174,1543}
          : std::vector<int>{50362,11249,222,29485,5975,17174,1543};
      for (int token : prompt) decode(token, pos++, false);
      decode(kSot, pos++, false);
    }
    decode(language_token, pos++, false);
    decode(kTranscribe, pos++, false);
    auto logits = decode(kNoTimestamps, pos++);

    const int max_tokens = std::clamp(valid * 12 / 100, 8, kCache - pos);
    for (int i = 0; i < max_tokens; ++i) {
      // Keep text and the end token. Prompt/control and timestamp tokens are excluded.
      auto best = std::max_element(logits.begin(), logits.begin() + kEot + 1);
      const int token = static_cast<int>(best - logits.begin());
      if (token == kEot) return result;
      result.tokens.push_back(token);
      logits = decode(token, i + pos);
    }
    // Allow exactly the budget when followed by EOT. Otherwise retry on CPU.
    Require(std::max_element(logits.begin(), logits.begin() + kEot + 1) == logits.begin() + kEot);
    return result;
  }

 private:
  static constexpr int kVocab = 51866;
  struct Cache {
    std::string cross, self_in, self_out;
  };

  static void Require(bool valid) {
    if (!valid) throw std::runtime_error("Unexpected Qualcomm Turbo tensor or runtime failure");
  }

  const QnnModel &encoder_;
  const QnnModel &decoder_;
  std::vector<Cache> caches_;
};

}  // namespace sherpa_onnx
#endif
