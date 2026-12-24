#include "classic_faster_batch.h"
#include "classic_faster_packet.h"
#include <cstdlib>
#include <fstream>
#include <iomanip>
#include <iostream>
#include <limits>
#include <stdexcept>
#include <vector>

template<class T> void list(const std::vector<T>& values){
    std::cout<<'[';
    for(size_t i=0;i<values.size();++i){if(i)std::cout<<',';std::cout<<values[i];}
    std::cout<<']';
}
int main(int argc,char** argv) {
    try {
        if(argc<4||argc>11)throw std::invalid_argument("Pass externally verified model directory, explicit sensitivity, and 1–8 packed Float32 windows.");
        using studio::classic::FasterSensitivity;
        const std::string label(argv[2]);
        const auto sensitivity=label=="balanced"?FasterSensitivity::Balanced:
              label=="conservative"?FasterSensitivity::Conservative:
              label=="aggressive"?FasterSensitivity::Aggressive:throw std::invalid_argument("Unknown native sensitivity.");
        std::vector<studio::classic::FasterBatchWindow> windows;
        std::uint64_t offset=0;
        for(int i=3;i<argc;++i) {
            std::ifstream in(argv[i],std::ios::binary|std::ios::ate);
            const auto size=in.tellg();
            if(size<=0||size%4||size>480000*4)throw std::invalid_argument("Invalid window");
            std::vector<float> pcm(static_cast<size_t>(size)/4);
            in.seekg(0);
            if(!in.read(reinterpret_cast<char*>(pcm.data()),size))throw std::runtime_error("Window read failed");
            const auto n=pcm.size();windows.push_back({offset,std::move(pcm)});offset+=n;
        }
        studio::classic::FasterDecodeSession session(argv[1],sensitivity);
        const auto rows=session.generate_aligned(windows);
        const auto wire=studio::classic::encode_faster_packet(rows);
        std::cerr<<"Validated FST1 bytes: "<<wire.size()<<'\n';
        if(const char* packet_path=std::getenv("STUDIO_FASTER_PACKET")){

            std::ofstream packet(packet_path,std::ios::binary);
            if(!packet.write(reinterpret_cast<const char*>(wire.data()),wire.size()))
                throw std::runtime_error("Actual Faster FST1 write failed.");
        }
        std::cout<<std::setprecision(std::numeric_limits<double>::max_digits10);
        for(const auto& w:rows) {
            const auto& r=w.raw;const auto& p=w.plan;
            std::cout<<"{\"offset\":"<<r.offset_samples<<",\"samples\":"<<r.sample_count<<",\"score\":"<<r.score
                <<",\"avg_logprob\":"<<r.avg_logprob<<",\"no_speech_prob\":"<<r.no_speech_prob
                <<",\"capped\":"<<(r.generation_limit_reached?"true":"false")<<",\"tokens\":";
            list(r.ids);
            std::cout<<",\"seek\":"<<p.seek_frame<<",\"frames\":"<<p.frames<<",\"text\":";list(p.text);
            std::cout<<",\"deferred_text\":";list(p.deferred_text);
            std::cout<<",\"segments\":[";
            for(size_t i=0;i<p.segments.size();++i){
                if(i)std::cout<<',';
                const auto& s=p.segments[i];
                std::cout<<"{\"start\":"<<s.start<<",\"end\":"<<s.end<<",\"tokens\":";
                list(s.tokens);std::cout<<'}';
            }
            std::cout<<"],\"probabilities\":";list(w.probabilities);
            std::cout<<",\"path\":[";
            for(size_t i=0;i<w.path.size();++i){
                if(i)std::cout<<',';
                std::cout<<'['<<w.path[i].first<<','<<w.path[i].second<<']';
            }
            std::cout<<"]}\n";
        }
        if(!session.try_close())throw std::runtime_error("Decoder failed to close");
        return 0;
    }catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}
}
