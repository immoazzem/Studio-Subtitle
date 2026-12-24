#include "classic_faster_batch.h"
#include <fstream>
#include <iomanip>
#include <iostream>
#include <limits>
#include <stdexcept>
#include <vector>

int main(int argc,char** argv) {
    try {
        if(argc<3||argc>10)throw std::invalid_argument("Pass externally verified model directory and 1–8 speech-only Float32 windows");
        std::vector<studio::classic::FasterBatchWindow> windows;
        std::uint64_t offset=0;
        for(int i=2;i<argc;++i) {
            std::ifstream in(argv[i],std::ios::binary|std::ios::ate);
            const auto size=in.tellg();
            if(size<=0||size%4||size>480000*4)throw std::invalid_argument("Invalid window byte extent");
            std::vector<float> pcm(static_cast<size_t>(size)/4);
            in.seekg(0);
            if(!in.read(reinterpret_cast<char*>(pcm.data()),size))throw std::runtime_error("Window read failed");
            const auto count=pcm.size();
            windows.push_back({offset,std::move(pcm)});
            offset+=count;
        }
        studio::classic::FasterDecodeSession session(argv[1]);
        auto rows=session.generate(windows);
        std::cout<<std::setprecision(std::numeric_limits<float>::max_digits10);
        for(const auto& r:rows) {
            std::cout<<"{\"offset\":"<<r.offset_samples<<",\"samples\":"<<r.sample_count<<",\"score\":"<<r.score
                <<",\"avg_logprob\":"<<r.avg_logprob<<",\"no_speech_prob\":"<<r.no_speech_prob
                <<",\"capped\":"<<(r.generation_limit_reached?"true":"false")<<",\"tokens\":[";
            for(size_t i=0;i<r.ids.size();++i){if(i)std::cout<<',';std::cout<<r.ids[i];}
            std::cout<<"]}\n";
        }
        if(!session.try_close())throw std::runtime_error("Decoder failed to close");
        return 0;
    }catch(const std::exception& e) {std::cerr<<e.what()<<'\n';return 1;}
}
