// Real upstream file API through the same C++ core used by JNI; no mocks.
#include "tinyasr_bridge.h"
#include <cmath>
#include <iostream>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>

namespace {
void require(bool ok, const char *what) {
    if (!ok) throw std::runtime_error(what);
}
template<class F> void rejects(F action, const char *what) {
    try { action(); } catch (const std::exception&) { return; }
    throw std::runtime_error(what);
}
}
int main(int argc, char **argv) {
    if (argc != 3 && argc != 4) {
        std::cerr << "usage: test-tinyasr-host ja.tzf silero_vad.onnx [speech.s16le.pcm]\n"; return 2;
    }
    try {
        using namespace studio_tinyasr;
        Bridge bridge;
        rejects([&]{bridge.open("/invalid/ja.tzf",argv[2],1);},"missing recognizer accepted");
        rejects([&]{bridge.open(argv[1],"/invalid/silero_vad.onnx",1);},"missing VAD accepted");
        rejects([&]{bridge.open(argv[1],argv[2],0);},"invalid thread count accepted");
        rejects([&]{bridge.new_file(999);},"unknown model handle accepted");
        auto model=bridge.open(argv[1],argv[2],2);
        auto file=bridge.new_file(model);
        require(model>0 && file>0 && model!=file,"nonunique native handles");
        rejects([&]{bridge.close_model(file);},"wrong handle type accepted");
        rejects([&]{bridge.close_file(model);},"wrong handle type accepted");
        rejects([&]{bridge.next(model);},"model treated as file handle");
        rejects([&]{bridge.close_model(model);},"live file did not protect model lifetime");
        std::vector<float> silence(16003,0.0f);
        std::vector<float> invalid(1,std::nanf(""));
        rejects([&]{bridge.push(file,invalid.data(),invalid.size());},"NaN PCM accepted");
        invalid[0]=1.01f;
        rejects([&]{bridge.push(file,invalid.data(),invalid.size());},"out-of-range PCM accepted");
        rejects([&]{bridge.push(file,silence.data(),MAX_PCM_SAMPLES+1);},"overlarge PCM accepted");
        auto drain=[&]{
            while(auto piece=bridge.next(file)) require(*piece=="[]","digital silence emitted transcript words");
        };
        for(int i=0;i<18;++i) { bridge.push(file,silence.data(),silence.size()); drain(); }
        bridge.finish(file); drain();
        require(!bridge.next(file),"drained file returned extra content");
        rejects([&]{bridge.push(file,silence.data(),1);},"post-finish PCM accepted");
        bridge.finish(file); // safe idempotent flush
        bridge.close_file(file);
        rejects([&]{bridge.next(file);},"closed file usable");
        rejects([&]{bridge.close_file(file);},"stale file close accepted");
        auto next=bridge.new_file(model);
        require(next>file,"handle reused prematurely");
        bridge.finish(next);
        require(!bridge.next(next),"empty audio produced content");
        bridge.close_file(next);
        if (argc == 4) {
            std::ifstream input(argv[3],std::ios::binary|std::ios::ate);
            require(input.good(),"Could not open speech PCM");
            const auto bytes=input.tellg();
            require(bytes > 0 && bytes <= std::streamoff(60*16000*2) &&
                (bytes % 2) == 0,"Speech PCM is empty, oversized or truncated");
            input.seekg(0);
            auto speech=bridge.new_file(model);
            size_t actual_words=0, actual_pieces=0;
            auto speech_drain=[&]{
                while(auto piece=bridge.next(speech)) {
                    require(!piece->empty() && piece->front()=='[' && piece->back()==']',"Native returned malformed piece envelope");
                    ++actual_pieces;
                    if (piece->find("\"text\"")!=std::string::npos) ++actual_words;
                }
            };
            while(input.peek()!=std::char_traits<char>::eof()) {
                std::vector<float> pcm;
                for(size_t i=0;i<8003;++i) {
                    char lo{},hi{};
                    if (!input.get(lo)) break;
                    require(bool(input.get(hi)),"Speech PCM truncated");
                    unsigned u=static_cast<unsigned char>(lo)|(static_cast<unsigned>(static_cast<unsigned char>(hi))<<8);
                    int sample=u<=32767 ? static_cast<int>(u) : static_cast<int>(u)-65536;
                    pcm.push_back(sample/32768.0f);
                }
                bridge.push(speech,pcm.data(),pcm.size());
                speech_drain();
            }
            bridge.finish(speech);speech_drain();
            require(actual_pieces>0 && actual_words>0,"Original speech fixture emitted no actual text-bearing piece");
            std::cout << "Real speech: " << actual_pieces << " JSON pieces, " << actual_words << " text-bearing pieces\n";
            bridge.close_file(speech);
        }
        bridge.close_model(model);
        rejects([&]{bridge.new_file(model);},"closed model usable");
        rejects([&]{bridge.close_model(model);},"stale model close accepted");
        std::cout << "TinyASR v10 real Japanese full-context file API: 18 non-frame-aligned neutral PCM pushes, silence, empty, finish/drain, model errors and stale handle/lifetime guards passed\n";
        return 0;
    } catch(const std::exception& e) {
        std::cerr << "TinyASR host contract failed: " << e.what() << "\n"; return 1;
    }
}
