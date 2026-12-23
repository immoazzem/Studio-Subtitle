#include "classic_balanced_window.h"
#include <iostream>
#include <fstream>
#include <limits>
#include <cassert>
using namespace studio::classic;
int main(int argc,char**argv){
    if(argc!=3)return 2;
    auto read=[](const char* path) {
        std::ifstream in(path,std::ios::binary|std::ios::ate);
        if(!in||in.tellg()<=0||in.tellg()%4)throw std::runtime_error("fixture");
        auto n=in.tellg()/4;std::vector<float> f(n);
        in.seekg(0);in.read(reinterpret_cast<char*>(f.data()),n*4);
        if(!in)throw std::runtime_error("fixture read");
        return f;
    };
    auto pcm=read(argv[1]);auto reference=read(argv[2]);
    int failed=0;
    auto expect=[&](bool ok,const char*name){ std::cout<<(ok?"PASS ":"FAIL ")<<name<<"\n";failed+=!ok; };
    auto reject=[&](auto f){try{f();return false;}catch(const std::exception&){return true;}};
    auto actual=balanced_window_mel(pcm,{});
    float maxDiff=0;for(size_t i=0;i<actual.size()&&i<reference.size();i++)maxDiff=std::max(maxDiff,std::abs(actual[i]-reference[i]));
    expect(actual.size()==240000&&reference.size()==actual.size()&&maxDiff<=1e-4f,"actual neutral padded Mel matches reference");
    std::cout<<"max_abs_diff="<<maxDiff<<"\n";
    expect(reject([&]{balanced_window_mel(std::vector<float>(15),{});}),"reject underlength");
    expect(reject([&]{balanced_window_mel(std::vector<float>(480001),{});}),"reject overlength");
    expect(reject([&]{balanced_window_mel(std::vector<float>(16,1.1f),{});}),"reject out-of-range samples");
    expect(reject([&]{balanced_window_mel(std::vector<float>(16,std::numeric_limits<float>::quiet_NaN()),{});}),"reject nonfinite samples");
    expect(reject([&]{balanced_window_mel(pcm,[]{throw std::runtime_error("cancelled");});}),"cancel before computation");
    auto ids=std::vector<size_t>{50364,10,50370};
    expect(encode_balanced_window({ids},{-.1f},.2f)==trial::encode(ids,-.1f,.2f,0),"exact genuine CTL1 metadata");
    auto capped=std::vector<size_t>(444,10);
    expect(encode_balanced_window({capped},{-.1f},.9f)==trial::encode(capped,-.1f,.9f,trial::capped),"cap conservative, no synthetic no-speech");
    expect(reject([&]{encode_balanced_window({ids,ids},{-.1f},.2f);}),"reject unexpected hypothesis count");
    expect(reject([&]{encode_balanced_window({ids},{},.2f);}),"reject missing score");
    expect(reject([&]{encode_balanced_window({ids},{-.1f},1.1f);}),"reject invalid probability");
    expect(reject([&]{encode_balanced_window({{51865}},{-.1f},.2f);}),"reject out-of-vocabulary token");
    return failed!=0;
}
