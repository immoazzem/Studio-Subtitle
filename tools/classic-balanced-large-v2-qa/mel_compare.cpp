#include "classic_mel.h"
#include <algorithm>
#include <cmath>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <stdexcept>
#include <vector>
std::vector<float> load(const char* path, size_t n) {
    std::ifstream f(path,std::ios::binary|std::ios::ate);
    if(!f || f.tellg()!=static_cast<std::streamoff>(n*sizeof(float))) throw std::runtime_error("bad size");
    f.seekg(0); std::vector<float> x(n); f.read(reinterpret_cast<char*>(x.data()),n*sizeof(float));
    if(!f) throw std::runtime_error("bad read"); return x;
}
double compare(const char* label,const std::vector<float>& a,const std::vector<float>& b) {
    if (a.size()!=b.size()) throw std::runtime_error("size mismatch");
    double max=0,avg=0,rms=0,tail=0,active=0; size_t over=0;
    for(size_t i=0;i<a.size();i++) {
        if(!std::isfinite(a[i])||!std::isfinite(b[i])) throw std::runtime_error("nonfinite");
        double d=std::abs(static_cast<double>(a[i])-b[i]);max=std::max(max,d);avg+=d;rms+=d*d;
        if(i%3000<901) active=std::max(active,d); else tail=std::max(tail,d);
        if(d>1e-4) over++;
    }
    std::cout<<std::setprecision(10)<<label<<" count="<<a.size()<<" max="<<max<<" mean="<<avg/a.size()<<" rms="<<std::sqrt(rms/a.size())<<" max_active="<<active<<" max_tail="<<tail<<" over_1e-4="<<over<<"\n";
    return max;
}
int main(int argc,char** argv) {
    if(argc!=3) return 2;
    auto pcm=load(argv[1],144000); auto reference=load(argv[2],240000);
    auto shortMel=studio::classic::tiny_log_mel(pcm.data(),pcm.size());
    compare("short native vs 30s padded host",shortMel,reference);
    pcm.resize(480000,0);
    auto paddedMel=studio::classic::tiny_log_mel(pcm.data(),pcm.size());
    const auto nativeError=compare("padded native vs padded host",paddedMel,reference);
    auto reader=[&](int64_t start,int count) {return std::vector<float>(pcm.begin()+start,pcm.begin()+start+count);};
    studio::classic::TinyLogicalMel logical(pcm.size(),reader);
    auto logicalMel=logical.window(0,3000);
    const auto logicalError=compare("padded logical vs padded host",logicalMel,reference);
    const auto logicalNativeError=compare("padded logical vs padded native",logicalMel,paddedMel);
    if(nativeError>1e-5 || logicalError>1e-5 || logicalNativeError>1e-6) {
        std::cerr<<"PADDED_NATIVE_MEL_QA_FAIL\n"; return 1;
    }
    std::cout<<"PADDED_NATIVE_MEL_QA_PASS\n";
}
