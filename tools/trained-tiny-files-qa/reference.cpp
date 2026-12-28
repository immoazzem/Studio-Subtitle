// Standalone Linux reference against the ORIGINAL pinned CrispASR tree, not Studio or its JNI.
#include "crispasr_session.h"
#include "firered_vad.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <fstream>
#include <iostream>
#include <stdexcept>
#include <string>
#include <utility>
#include <vector>
struct crispasr_open_params_v1 {
    int abi_version,n_threads,use_gpu,verbosity,flash_attn,n_gpu_layers;
    int reserved[6];
};
static std::string hex(const char* s) {
    std::string r;
    if(s) for(const auto* p=reinterpret_cast<const unsigned char*>(s);*p;++p) {
        r.push_back("0123456789abcdef"[*p>>4]);r.push_back("0123456789abcdef"[*p&15]);
    }
    return r;
}
using Span=std::pair<int,int>;
static std::vector<Span> groups(std::vector<Span> spans,int n) {
    std::sort(spans.begin(),spans.end());
    std::vector<Span> merged, grouped;
    for(auto [a,b]:spans) {
        a=std::clamp(a,0,n); b=std::clamp(b,a,n);
        if(b<=a) continue;
        if(!merged.empty() && a<=merged.back().second) merged.back().second=std::max(b,merged.back().second);
        else merged.emplace_back(a,b);
    }
    for(size_t i=0;i<merged.size();++i) {
        auto [a,b]=merged[i];
        int pos=std::max({0,a-1600,i?(merged[i-1].second+a)/2:0});
        int lim=std::min({n,b+1600,i+1<merged.size()?(b+merged[i+1].first)/2:n});
        while(pos<lim) {
            int end=std::min(lim,pos+48000);
            if(lim>end && lim-end<3200) end=lim-3200;
            if(!grouped.empty() && pos-grouped.back().second<=4800 && end-grouped.back().first<=48000)
                grouped.back().second=end;
            else if(end-pos>=3200) grouped.emplace_back(pos,end);
            pos=end;
        }
    }
    return grouped;
}
int main(int argc,char** argv) {
    if(argc!=5) return 2;
    constexpr int n=144000;
    std::vector<int16_t> pcm(n);std::ifstream in(argv[1],std::ios::binary);
    if(!in.read(reinterpret_cast<char*>(pcm.data()),2*n) || in.peek()!=std::char_traits<char>::eof()) return 3;
    std::vector<float> audio;audio.reserve(n);for(auto s:pcm)audio.push_back(s/32768.0f);
    auto* vad=firered_vad_init(argv[2]);if(!vad)return 4;
    firered_vad_segment* out=nullptr;int count=0;
    if(firered_vad_detect(vad,audio.data(),n,&out,&count,0.4f,0.20f,0.20f)!=0 || count<1 || !out) return 5;
    std::vector<Span> spans;
    for(int i=0;i<count;++i) spans.emplace_back(std::lround(out[i].start_sec*16000.f),std::lround(out[i].end_sec*16000.f));
    std::free(out);firered_vad_free(vad);
    const crispasr_open_params_v1 params{2,2,0,0,0,0,{}};
    auto* session=crispasr_session_open_with_params(argv[3],"whisper",&params);if(!session) return 6;
    std::ofstream f(argv[4]);if(!f)return 7;
    for(auto [a,b]:groups(spans,n)) {
        f<<"G\t"<<a<<"\t"<<b<<"\n";
        auto* response=crispasr_session_transcribe_lang(session,audio.data()+a,b-a,"ja");
        if(!response)return 8;
        for(int j=0;j<crispasr_session_result_n_segments(response);++j) {
            f<<"S\t"<<crispasr_session_result_segment_t0(response,j)<<"\t"<<crispasr_session_result_segment_t1(response,j)<<"\t"<<hex(crispasr_session_result_segment_text(response,j))<<"\n";
            for(int k=0;k<crispasr_session_result_n_tokens(response,j);++k)
                f<<"T\t"<<crispasr_session_result_token_t0(response,j,k)<<"\t"<<crispasr_session_result_token_t1(response,j,k)<<"\t"<<hex(crispasr_session_result_token_text(response,j,k))<<"\n";
            for(int k=0;k<crispasr_session_result_n_words(response,j);++k)
                f<<"W\t"<<crispasr_session_result_word_t0(response,j,k)<<"\t"<<crispasr_session_result_word_t1(response,j,k)<<"\t"<<hex(crispasr_session_result_word_text(response,j,k))<<"\n";
        }
        crispasr_session_result_free(response);
    }
    crispasr_session_close(session);return f.good()?0:9;
}
