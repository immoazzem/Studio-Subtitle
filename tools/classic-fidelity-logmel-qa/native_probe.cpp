// Host oracle for the independent native kernel, not part of the APK.
#include "../../app/src/main/cpp/fidelity_logmel/fidelity_mel.h"
#include <fstream>
#include <string>
#include <stdexcept>
int main(int argc,char** argv) {
  if(argc!=3) return 2;
  std::ifstream in(argv[1], std::ios::binary|std::ios::ate);
  if(!in) return 3;
  auto bytes=in.tellg();if(bytes<0 || bytes>1920000*4 || bytes%4) return 4;
  in.seekg(0); std::vector<float> pcm(bytes/4);
  in.read(reinterpret_cast<char*>(pcm.data()),bytes);
  auto result=fidelity::padded(pcm);
  std::ofstream out(argv[2],std::ios::binary);
  out.write(reinterpret_cast<const char*>(result.data()),result.size()*4);
  return out?0:5;
}
