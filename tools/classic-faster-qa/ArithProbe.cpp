// Standalone diagnostic-only probe, deliberately includes existing native MEL internals.
// Not linked to Android app; candidate is the exact NumPy 2.2.6 pocketfft source.
#include "classic_mel.cpp"
#include "pocketfft_hdronly.h"
#include <cstring>

extern "C" void studio_tables(float* window,float* filters) {
    using namespace studio::classic;
    const auto& table=tables();
    std::copy(table.hann.begin(),table.hann.end(),window);
    std::fill(filters,filters+80*201,0.f);
    for(int b=0;b<80;++b) for(auto w:table.filters[b]) filters[b*201+w.bin]=w.weight;
}
extern "C" void studio_old_fft(const float* in,float* out,size_t rows) {
    using namespace studio::classic;
    const auto& table=tables();
    std::array<Complex,400> spectrum{};
    for(size_t r=0;r<rows;++r){
        fft(in+r*400,1,spectrum.data(),400,table);
        for(int k=0;k<201;++k){out[2*(r*201+k)]=static_cast<float>(spectrum[k].real());out[2*(r*201+k)+1]=static_cast<float>(spectrum[k].imag());}
    }
}
extern "C" void studio_pocketfft(const float* in,float* out,size_t rows){
    pocketfft::shape_t shape{rows,400},axes{1};
    pocketfft::stride_t si{400*4,4},so{201*8,8};
    std::vector<std::complex<float>> spectrum(rows*201);
    pocketfft::r2c(shape,si,so,axes,pocketfft::FORWARD,in,spectrum.data(),1.f,1);
    for(size_t i=0;i<spectrum.size();++i){out[2*i]=spectrum[i].real();out[2*i+1]=spectrum[i].imag();}
}
extern "C" void studio_pocketfft_double(const float* in,float* out,size_t rows){
    pocketfft::shape_t shape{rows,400},axes{1};
    pocketfft::stride_t si{400*8,8},so{201*16,16};
    std::vector<double> converted(in,in+rows*400);
    std::vector<std::complex<double>> spectrum(rows*201);
    pocketfft::r2c(shape,si,so,axes,pocketfft::FORWARD,converted.data(),spectrum.data(),1.,1);
    for(size_t i=0;i<spectrum.size();++i){out[2*i]=static_cast<float>(spectrum[i].real());out[2*i+1]=static_cast<float>(spectrum[i].imag());}
}
extern "C" void studio_power(const float* in,float* out,size_t rows){
    for(size_t i=0;i<rows*201;++i){
        const auto magnitude=std::hypot(in[2*i],in[2*i+1]);
        out[i]=magnitude*magnitude;
    }
}
extern "C" void studio_power_numpy(const float* in,float* out,size_t rows){
    // Finite-input branch of NumPy 2.2.6 simd_cabsolute, with FMA as on ARM64 NEON.
    for(size_t i=0;i<rows*201;++i){
        const float a=std::abs(in[2*i]),b=std::abs(in[2*i+1]);
        const float hi=std::max(a,b),lo=std::min(a,b);
        const float ratio=hi==0.f?0.f:lo/hi;
        const float magnitude=std::sqrt(std::fma(ratio,ratio,1.f))*hi;
        out[i]=magnitude*magnitude;
    }
}
extern "C" void studio_matrix(const float* filters,const float* power,float* out,size_t rows,bool fma){
    for(int k=0;k<80;++k) for(size_t r=0;r<rows;++r){
        float sum=0;
        for(int j=0;j<201;++j)sum=fma?std::fma(filters[k*201+j],power[r*201+j],sum):sum+filters[k*201+j]*power[r*201+j];
        out[k*rows+r]=sum;
    }
}
extern "C" void studio_norm(const float* matrix,float* out,size_t count){
    float peak=-std::numeric_limits<float>::infinity();
    for(size_t i=0;i<count;++i){out[i]=std::log10(std::max(1e-10f,matrix[i]));peak=std::max(peak,out[i]);}
    for(size_t i=0;i<count;++i)out[i]=(std::max(out[i],peak-8.f)+4.f)/4.f;
}
