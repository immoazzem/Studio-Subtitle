// Numeric OpenAI Whisper front end, not Fast's NumPy path, Kaldi, or an ASR engine.
#define POCKETFFT_CACHE_SIZE 2
#include "../classic_ct2/third_party/pocketfft/pocketfft_hdronly.h"
#include "fidelity_mel.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <stdexcept>
#include <cstdint>

namespace fidelity {
namespace {
constexpr int bands=80, bins=201, width=400, hop=160;
struct Coefficient {uint8_t band,bin; float value;};
constexpr Coefficient filters[]={
#include "mel80_weights.inc"
};
}
std::vector<float> padded(const std::vector<float>& pcm) {
  if (pcm.empty() || pcm.size()>1920000) throw std::invalid_argument("Fidelity group sample count outside QA limit");
  if (!std::all_of(pcm.begin(),pcm.end(),[](float f){return std::isfinite(f) && std::abs(f)<=1.f;}))
    throw std::invalid_argument("Invalid normalized source PCM");
  const int count=static_cast<int>(pcm.size());
  const int frames=3000+count/hop; // right-pad 480000, center STFT and discard last frame
  std::vector<float> result(bands*frames,-10.f);
  std::array<float,width> hann{},input{};
  std::array<std::complex<float>,bins> spectrum{};
  std::array<float,bins> power{};
  const float phase=static_cast<float>(2.*3.14159265358979323846264338327950288/width);
  for(int i=0;i<width;i++) hann[i]=.5f-.5f*std::cos(i*phase);
  float peak=-10.f;
  for(int t=0;t<frames && t*hop-width/2<count;t++) {
    for(int i=0;i<width;i++) {
      // torch.stft default reflect is applied AFTER the 30s right pad.
      // The extreme right reflect contains only zeros and is dropped/silent.
      const int j=std::abs(t*hop+i-width/2);
      input[i]=(j<count ? pcm[j] : 0.f)*hann[i];
    }
    pocketfft::r2c<float>({width},{sizeof(float)},{sizeof(std::complex<float>)},
                          0,true,input.data(),spectrum.data(),1.f,1);
    for(int i=0;i<bins;i++){const float mag=std::abs(spectrum[i]); power[i]=mag*mag;}
    std::array<float,bands> sum{};
    for(auto c:filters)sum[c.band]=std::fma(c.value,power[c.bin],sum[c.band]);
    for(int b=0;b<bands;b++) {
      const float v=std::log10(std::max(1e-10f,sum[b]));
      result[b*frames+t]=v;peak=std::max(peak,v);
    }
  }
  // The global reference is the entire right-padded group, not each window.
  const float floor=peak-8.f;
  for(auto& value:result)value=(std::max(value,floor)+4.f)*.25f;
  return result;
}
}
