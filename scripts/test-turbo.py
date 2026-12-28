"""Exercise the real Turbo adapter with deterministic tensors, without an NPU."""
import subprocess
import tempfile
from pathlib import Path

header = Path(__file__).with_name('qnn-turbo-context.h').read_text()
program = r'''
#include <cassert>
#include <cstdint>
#include <vector>
#include <string>
struct OfflineWhisperDecoderResult { std::string lang; std::vector<int> tokens; };
struct QnnModel {
  mutable int step=0, reads=0;
  int end=4;
  std::vector<int32_t> TensorShape(std::string key) const {
    if (key=="input_features") return {1,128,3000};
    if (key=="attention_mask") return {1,1,1,200};
    return {1,51866,1,1};
  }
  bool Run() const {return true;}
  bool ZeroQuantizedInput(std::string) const {return true;}
  bool CanCopyQuantizedOutput(std::string,const QnnModel&,std::string) const {return true;}
  bool CopyQuantizedOutput(std::string,const QnnModel&,std::string) const {return true;}
  template<class T> bool SetInputTensorData(std::string key,T* p,size_t) const {
    if(key=="position_ids") step=*p;
    return true;
  }
  std::vector<float> GetOutputTensorData(std::string) const {
    ++reads;
    std::vector<float> v(51866);
    v[step==0 ? 50260 : step==end ? 50257 : 15]=1;
    return v;
  }
};
''' + '\n'.join(line for line in header.splitlines() if not line.startswith('#include "')) + r'''
int main(){
  QnnModel enc, dec;
  sherpa_onnx::QualcommTurboContext model(enc,dec);
  std::vector<float> audio(128*50);
  auto result=model.Run(audio,"");
  assert(result.lang=="zh" && result.tokens.size()==1 && dec.reads==3);
  dec.reads=0;
  assert(model.Run(audio,"en").lang=="en" && dec.reads==2);
  dec.end=14;
  assert(model.Run(audio,":tw").tokens.size()==1);
  dec.end=11;
  assert(model.Run(audio,"zh:cn").tokens.size()==1);
  assert(model.Run(audio,"zh").tokens.size()==8);
  dec.end=12;
  try {model.Run(audio,""); assert(false);} catch(const std::runtime_error&) {}
  try {model.Run(std::vector<float>(128*3001),""); assert(false);} catch(const std::runtime_error&) {}
}
'''
with tempfile.TemporaryDirectory() as tmp:
    out = Path(tmp) / 'test'
    subprocess.run(['c++','-std=c++17','-x','c++','-','-o',out],input=program,text=True,check=True)
    subprocess.run([out],check=True)
