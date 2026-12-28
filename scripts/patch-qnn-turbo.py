"""Adapt the pinned sherpa QNN implementation to the official Qualcomm Turbo graphs."""
from pathlib import Path
import shutil
import sys

root = Path(sys.argv[1]) / "sherpa-onnx/csrc"
qnn = root / "qnn"


def edit(path, old, new):
    source = path.read_text()
    if new in source:
        return
    if source.count(old) != 1:
        raise SystemExit(f"Unexpected upstream source in {path.name}: {old[:90]}")
    path.write_text(source.replace(old, new, 1))


shutil.copyfile(Path(__file__).with_name("qnn-turbo-context.h"), qnn / "qnn-turbo-context.h")
header = qnn / "qnn-model.h"
anchor = "  bool IsInitialized() const;"
edit(header, anchor, """  bool IsInitialized() const;
  bool CanCopyQuantizedOutput(const std::string &output, const QnnModel &target,
                              const std::string &input) const;
  bool CopyQuantizedOutput(const std::string &output, const QnnModel &target,
                           const std::string &input) const;
  bool ZeroQuantizedInput(const std::string &input) const;""")
source = qnn / "qnn-model.cc"
edit(source, '    auto char_buffer = ReadFile(binary_context_file);\n    std::vector<uint8_t> buffer(char_buffer.begin(), char_buffer.end());',
     '    auto buffer = ReadFile(binary_context_file);')
anchor = "  bool SetInputTensorData(const std::string &name, const float *p, int32_t n) {"
edit(source, anchor, """  Qnn_Tensor_t *ByteTensor(const std::string &name, bool output) const {
    const auto &names = output ? OutputTensorNames() : InputTensorNames();
    if (std::find(names.begin(), names.end(), name) == names.end()) return nullptr;
    auto tensor = name2tensor_.at(name);
    if (tensor->v1.dataType != QNN_DATATYPE_UFIXED_POINT_8 ||
        tensor->v1.quantizeParams.quantizationEncoding !=
            QNN_QUANTIZATION_ENCODING_SCALE_OFFSET) return nullptr;
    return tensor;
  }

""" + anchor)
anchor = "QnnModel::~QnnModel() = default;"
edit(source, anchor, anchor + """

bool QnnModel::CanCopyQuantizedOutput(const std::string &output,
                                    const QnnModel &target,
                                    const std::string &input) const {
  auto from = impl_->ByteTensor(output, true);
  auto to = target.impl_->ByteTensor(input, false);
  if (!from || !to || from->v1.clientBuf.dataSize != to->v1.clientBuf.dataSize ||
      TensorShape(output) != target.TensorShape(input)) return false;
  auto a = from->v1.quantizeParams.scaleOffsetEncoding;
  auto b = to->v1.quantizeParams.scaleOffsetEncoding;
  return a.offset == b.offset && a.scale == b.scale;
}

bool QnnModel::CopyQuantizedOutput(const std::string &output, const QnnModel &target,
                                 const std::string &input) const {
  if (!CanCopyQuantizedOutput(output, target, input)) return false;
  const auto &src = impl_->ByteTensor(output, true)->v1.clientBuf;
  const auto &dst = target.impl_->ByteTensor(input, false)->v1.clientBuf;
  std::memcpy(dst.data, src.data, src.dataSize);
  return true;
}

bool QnnModel::ZeroQuantizedInput(const std::string &input) const {
  auto tensor = impl_->ByteTensor(input, false);
  if (!tensor) return false;
  int zero = -tensor->v1.quantizeParams.scaleOffsetEncoding.offset;
  if (zero < 0 || zero > 255) return false;
  std::memset(tensor->v1.clientBuf.data, zero, tensor->v1.clientBuf.dataSize);
  return true;
}""")
edit(source, '#include <cstdint>', '#include <algorithm>\n#include <cstdint>\n#include <cstring>')

model = qnn / "offline-whisper-model-qnn.cc"
edit(model, '#include "sherpa-onnx/csrc/qnn/qnn-model.h"',
     '#include "sherpa-onnx/csrc/qnn/qnn-model.h"\n#include "sherpa-onnx/csrc/qnn/qnn-turbo-context.h"')
edit(model, "    InitDecoder();\n    PostInit();", """    InitDecoder();
    if (encoder_model_->HasTensor("input_features")) {
      turbo_ = std::make_unique<QualcommTurboContext>(*encoder_model_, *decoder_model_);
      feat_dim_ = QualcommTurboContext::kMelBins;
    } else {
      PostInit();
    }""")
edit(model, "  OfflineWhisperDecoderResult Run(std::vector<float> features) const {\n    std::lock_guard<std::mutex> lock(mutex_);",
     """  OfflineWhisperDecoderResult Run(std::vector<float> features,
                                    const std::string &language) const {
    std::lock_guard<std::mutex> lock(mutex_);
    if (turbo_) return turbo_->Run(features, language);""")
anchor = "  int32_t FeatureDim() const { return feat_dim_; }"
edit(model, anchor, anchor + "\n\n  std::unique_ptr<QualcommTurboContext> turbo_;")
edit(model, "OfflineWhisperModelQnn::Run(\n    std::vector<float> features) const {\n  return impl_->Run(std::move(features));",
     """OfflineWhisperModelQnn::Run(
    std::vector<float> features, const std::string &language) const {
  return impl_->Run(std::move(features), language);""")
header = qnn / "offline-whisper-model-qnn.h"
edit(header, 'Run(std::vector<float> features) const;', 'Run(std::vector<float> features, const std::string &language = "") const;')

template = root / "offline-recognizer-whisper-tpl-impl.h"
edit(template, "#include <memory>", """#include <memory>
#include <type_traits>

#if SHERPA_ONNX_ENABLE_QNN
#include "sherpa-onnx/csrc/qnn/offline-whisper-model-qnn.h"
#endif""")
template_source = template.read_text()
warning_start = template_source.find('    if (s->HasOption("language_candidates"))')
warning_end = template_source.find('    int32_t feat_dim = s->FeatureDim();', warning_start)
if warning_start >= 0 and warning_end >= 0:
    template.write_text(template_source[:warning_start] + template_source[warning_end:])
edit(template, '    auto r = model_->Run(std::move(f));',
     """    auto r = [&]() {
#if SHERPA_ONNX_ENABLE_QNN
      if constexpr (std::is_same_v<WhisperModel, OfflineWhisperModelQnn>) {
        return model_->Run(std::move(f), s->GetOption("language") + ":" + s->GetOption("chinese_script"));
      }
#endif
      return model_->Run(std::move(f));
    }();""")

edit(root / "offline-whisper-decoder.h", "int32_t max_tokens_per_second = 6;",
     "int32_t max_tokens_per_second = 6;\n  std::string chinese_script;")
edit(root / "offline-recognizer-whisper-impl.h", 's->GetOptionInt("max_tokens_per_second", 6)};',
     's->GetOptionInt("max_tokens_per_second", 6), s->GetOption("chinese_script")};')
cpu = root / "offline-whisper-greedy-search-decoder.cc"
anchor = "  bool enable_segment_timestamps = config_.enable_segment_timestamps;"
edit(cpu, anchor, """  const auto source_language = initial_tokens.size() > 1 ? initial_tokens[1] : -1;
  if (source_language == 50260 && model_->NoTimeStampsToken() == 50364) {
    if (params.chinese_script == "tw")
      initial_tokens.insert(initial_tokens.begin(), {50362,6784,118,25157,23141,223,23987,5975,17174,1543});
    if (params.chinese_script == "cn")
      initial_tokens.insert(initial_tokens.begin(), {50362,11249,222,29485,5975,17174,1543});
  }
""" + anchor)
for method in ("count", "at"):
    edit(cpu, f"id2lang.{method}(initial_tokens[1])", f"id2lang.{method}(source_language)")
