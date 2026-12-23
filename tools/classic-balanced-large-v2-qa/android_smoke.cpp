#include "android_smoke_contract.h"
#include <ctranslate2/models/whisper.h>
#include <chrono>
#include <fstream>
#include <iostream>
#include <limits>
#include <stdexcept>
#include <sys/resource.h>

using namespace ctranslate2;
using namespace studio_qa;
static void need(bool ok, const char* msg) { if (!ok) throw std::runtime_error(msg); }

int main(int argc, char** argv) {
    try {
        need(argc==3,"usage: smoke VERIFIED_MODEL_DIR VERIFIED_MEL_F32");
        constexpr size_t eot=50257, ts=50364;
        static_assert(sizeof(float)==4 && std::numeric_limits<float>::is_iec559,"binary32 required");
        const unsigned int endian=1;
        need(*reinterpret_cast<const unsigned char*>(&endian)==1,"little endian required");
        std::ifstream f(argv[2],std::ios::binary|std::ios::ate);
        need(f.good() && f.tellg()==static_cast<std::streamoff>(feature_count*sizeof(float)),"wrong feature length");
        f.seekg(0);
        std::vector<float> mel(feature_count);
        f.read(reinterpret_cast<char*>(mel.data()),feature_count*sizeof(float));
        need(f.good() && f.peek()==std::char_traits<char>::eof(),"short or trailing feature data");
        need(valid_features(mel),"invalid feature values");

        auto begin=std::chrono::steady_clock::now();
        ReplicaPoolConfig pool;
        pool.num_threads_per_replica=4;
        models::Whisper engine(argv[1],Device::CPU,ComputeType::INT8_FLOAT32,{0},false,pool);
        need(engine.get_first_replica().model()->effective_compute_type()==ComputeType::INT8_FLOAT32,
            "INT8 precision fallback");
        need(engine.is_multilingual()&&engine.n_mels()==80,"wrong checkpoint architecture");
        StorageView feats({1,80,3000},mel);
        auto encoded=engine.encode(feats,true).get();
        const std::vector<size_t> prompt{50258,50266,50359};
        models::WhisperOptions opt;
        opt.beam_size=2; opt.patience=1.2f; opt.length_penalty=1;
        opt.repetition_penalty=1.5f; opt.no_repeat_ngram_size=3;
        opt.max_length=448; opt.return_scores=true; opt.return_no_speech_prob=true;
        opt.suppress_blank=true; opt.suppress_tokens={-1}; opt.max_initial_timestamp_index=50;
        auto jobs=engine.generate(encoded,std::vector<std::vector<size_t>>{prompt},opt);
        need(jobs.size()==1,"wrong generation count");
        auto result=jobs[0].get();
        need(result.sequences_ids.size()==1&&result.scores.size()==1&&std::isfinite(result.scores[0]),
            "invalid generation result");
        need(std::isfinite(result.no_speech_prob)&&result.no_speech_prob>=0&&result.no_speech_prob<=.65f,
            "invalid speech confidence");
        const auto& ids=result.sequences_ids[0];
        need(ids.size()+4<opt.max_length,"decode capped");
        std::vector<size_t> text,times;
        for (size_t id:ids) {
            need(id<=51864,"invalid token");
            if (id<eot) text.push_back(id);
            if (id>=ts) times.push_back(id-ts);
        }
        need(!text.empty()&&valid_timestamps(times),"invalid timestamp result");
        auto aligns=engine.align(encoded,prompt,std::vector<std::vector<size_t>>{text},
            std::vector<size_t>{frame_count},7);
        need(aligns.size()==1,"wrong alignment count");
        auto a=aligns[0].get();
        need(valid_alignment(a.alignments,a.text_token_probs,text.size()),"invalid alignment");
        struct rusage usage{};
        need(getrusage(RUSAGE_SELF,&usage)==0,"could not measure peak RSS");
        auto elapsed=std::chrono::duration<double>(std::chrono::steady_clock::now()-begin).count();
        std::cout<<"BALANCED_LARGE_V2_QA_PASS compute_type=int8_float32 tokens="<<text.size()
            <<" timestamps="<<times.size()<<" align_pairs="<<a.alignments.size()
            <<" duration_ms=9000 peak_rss_kib="<<usage.ru_maxrss<<" no_speech="<<result.no_speech_prob
            <<" seconds="<<elapsed<<'\n';
        return 0;
    } catch (const std::exception& e) {
        std::cerr<<"BALANCED_LARGE_V2_QA_FAIL "<<e.what()<<'\n';
        return 1;
    }
}
