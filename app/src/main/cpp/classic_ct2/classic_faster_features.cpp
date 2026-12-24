#include "classic_faster_batch.h"
#include "third_party/pocketfft/pocketfft_hdronly.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <limits>
#include <stdexcept>
#include <utility>

// Faster-only feature arithmetic. Source-grounded ARM64 QA comparison:
// Faster-Whisper ed9a06c FeatureExtractor(chunk)[..., :-1], NumPy v2.2.6
// _pocketfft.py / _pocketfft_umath.cpp, finite branch of
// loops_unary_complex.dispatch.c.src (NumPy BSD-3-Clause, see notices).
// No change to Tiny/Balanced log-Mel implementation or model weighting.
//
// Pocketfft BSD-3-Clause, exact NumPy v2.2.6 submodule commit 33ae5dc9;
// source SHA-256 50f4ddbe60432325f560c706b6f1c49f9e0949fc7f20ae6499f2299e37d9790c.

namespace studio::classic {
namespace {
constexpr std::size_t nfft=400, hop=160, bins=201, bands=80, model_frames=3000;
constexpr double pi=3.14159265358979323846264338327950288;
using Check=std::function<void()>;
void checkpoint(const Check& c){if(c)c();}

struct Tables {
    std::array<float,nfft> hann{};
    std::array<std::array<float,bins>,bands> weights{};
    Tables(){
        for(std::size_t j=0;j<nfft;++j)hann[j]=static_cast<float>(0.5-0.5*std::cos(2*pi*j/nfft));
        std::array<double,bands+2> edges{};
        for(std::size_t i=0;i<edges.size();++i){
            const double mel=45.245640471924965*i/(bands+1);
            edges[i]=mel<15 ? (200.0/3.0)*mel : 1000*std::exp(std::log(6.4)/27*(mel-15));
        }
        for(std::size_t b=0;b<bands;++b){
            const auto lo=edges[b],mid=edges[b+1],hi=edges[b+2];
            for(std::size_t k=0;k<bins;++k){
                const double hz=40*k;
                const double w=std::min((hz-lo)/(mid-lo),(hi-hz)/(hi-mid))*(2/(hi-lo));
                if(w>0)weights[b][k]=static_cast<float>(w);
            }
        }
    }
};
const Tables& tables(){static const Tables t;return t;}

std::int64_t reflect(std::int64_t index,std::int64_t len){
    const auto period=2*(len-1);
    const auto rem=(index%period+period)%period;
    return rem<len?rem:period-rem;
}
}

std::vector<float> faster_input_mel(const std::vector<float>& pcm,const Check& c) {
    checkpoint(c);
    if(pcm.empty()||pcm.size()>hop*model_frames)throw std::invalid_argument("Invalid Classic Faster PCM extent.");
    for(std::size_t i=0;i<pcm.size();++i){
        if((i&4095)==0)checkpoint(c);
        if(!std::isfinite(pcm[i])||std::abs(pcm[i])>1.f)throw std::invalid_argument("Invalid normalized Classic Faster PCM.");
    }
    const auto& t=tables();
    const auto input=static_cast<std::int64_t>(pcm.size());
    const auto padded=input+hop;
    // One extra feature column participates in peak normalization, then is discarded.
    const auto rows=pcm.size()/hop+1;
    std::vector<float> power(rows*bins);
    {
        // Pinned NumPy FFT dispatch uses the double kernel for the float32 input + default
        // factor, produces complex64 output. Float32 Hann multiplication precedes double cast.
        // Memory bound: <= 3001x400 doubles + 3001x201 complex<double> for one window.
        std::vector<double> windowed(rows*nfft);
        for(std::size_t r=0;r<rows;++r){
            if((r&7)==0)checkpoint(c);
            for(std::size_t j=0;j<nfft;++j){
                const auto at=reflect(static_cast<std::int64_t>(r*hop+j)-static_cast<std::int64_t>(nfft/2),padded);
                const float v=(at<input?pcm[static_cast<std::size_t>(at)]:0.f)*t.hann[j];
                windowed[r*nfft+j]=v;
            }
        }
        checkpoint(c);
        std::vector<std::complex<double>> spectrum(rows*bins);
        const pocketfft::shape_t shape{rows,nfft}, axes{1};
        const pocketfft::stride_t strides_in{static_cast<std::ptrdiff_t>(nfft*sizeof(double)),
                                              static_cast<std::ptrdiff_t>(sizeof(double))};
        const pocketfft::stride_t strides_out{static_cast<std::ptrdiff_t>(bins*sizeof(std::complex<double>)),
                                               static_cast<std::ptrdiff_t>(sizeof(std::complex<double>))};
        // Real FFT across all rows, 1 thread. No DTW/alignment or inference in this function.
        pocketfft::r2c(shape,strides_in,strides_out,axes,pocketfft::FORWARD,windowed.data(),spectrum.data(),1.,1);
        checkpoint(c);
        for(std::size_t i=0;i<spectrum.size();++i){
            if((i&4095)==0)checkpoint(c);
            const float a=std::abs(static_cast<float>(spectrum[i].real()));
            const float b=std::abs(static_cast<float>(spectrum[i].imag()));
            // NumPy SIMD finite-input complex absolute algorithm (ARM64 FMA). Keeping
            // magnitude and then squaring is intentional; a squared complex norm rounds differently.
            const float hi=std::max(a,b),lo=std::min(a,b);
            const float ratio=hi==0.f?0.f:lo/hi;
            const float magnitude=std::sqrt(std::fma(ratio,ratio,1.f))*hi;
            power[i]=magnitude*magnitude;
        }
    } // release both FFT buffers before allocating full features/results.
    std::vector<float> mel(bands*rows);
    float peak=-std::numeric_limits<float>::infinity();
    for(std::size_t b=0;b<bands;++b){
        checkpoint(c);
        for(std::size_t r=0;r<rows;++r){
            if((r&127)==0)checkpoint(c);
            // Explicit fused dot product follows the ARM NumPy BLAS arithmetic.
            // Accumulate in bin order; do not use double summation or reassociate.
            float sum=0;
            for(std::size_t k=0;k<bins;++k)sum=std::fma(t.weights[b][k],power[r*bins+k],sum);
            const float l=std::log10(std::max(1e-10f,sum));
            mel[b*rows+r]=l;
            peak=std::max(peak,l);
        }
    }
    std::vector<float> result(bands*model_frames,0.f);
    for(std::size_t b=0;b<bands;++b){
        checkpoint(c);
        // Drop one column AFTER normalization (but include it when determining peak).
        for(std::size_t r=0;r+1<rows;++r)
            result[b*model_frames+r]=(std::max(mel[b*rows+r],peak-8.f)+4.f)/4.f;
    }
    checkpoint(c);
    return result;
}
}
