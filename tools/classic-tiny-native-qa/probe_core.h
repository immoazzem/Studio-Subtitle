// Test-only linked against pinned CTranslate2. No filesystem writes or transcript output.
#pragma once
#include <ctranslate2/models/whisper.h>
#include <ctranslate2/types.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <fstream>
#include <stdexcept>
#include <vector>
#include "classic_mel.h"

namespace studio::tinyqa {
inline void require(bool x, const char* error) { if (!x) throw std::runtime_error(error); }
inline std::vector<float> read_fixture(const std::string& p) {
    std::ifstream f(p,std::ios::binary);
    std::vector<float> x(144000);
    f.read(reinterpret_cast<char*>(x.data()),x.size()*sizeof(float));
    require(f.good() && f.peek()==std::char_traits<char>::eof(),"QA_FIXTURE_LENGTH");
    require(std::all_of(x.begin(),x.end(),[](float v){ return std::isfinite(v) && std::abs(v)<=1.f; }),
            "QA_FIXTURE_NONFINITE");
    return x;
}
struct Cancelled {};
struct Result { std::int32_t effective; std::int32_t windows; std::int32_t token_count; };
template <class Check, class Telemetry>
Result run(const std::string& dir, const std::string& pcm, int mode, int seconds,
           Check check, Telemetry telemetry) {
    using ctranslate2::ComputeType;
    using ctranslate2::Device;
    namespace ct = ctranslate2::models;
    require((mode==0 || mode==1) && (seconds==31||seconds==93),"QA_BAD_ARGS");
    require(mode==0 || ctranslate2::mayiuse_int8(Device::CPU, 0),"QA_CPU_INT8_UNSUPPORTED");
    const auto expected = mode ? ComputeType::INT8_FLOAT32 : ComputeType::FLOAT32;
    const auto source = read_fixture(pcm);
    auto len=static_cast<std::size_t>(seconds)*16000;
    // Reproducible neutral clip/silence pattern (intentionally no VAD; only exact backend capability).
    auto read=[&](std::size_t at,std::size_t n) {
        check();
        std::vector<float> r(n,0);
        for(std::size_t i=0;i<n;++i) {
            auto t=(at+i)%184000;
            if(t>=16000 && t<160000) r[i]=source[t-16000];
        }
        return r;
    };
    check();
    auto model=ct::Model::load(dir, Device::CPU, 0, expected);
    require(model->effective_compute_type()==expected && model->requested_compute_type()==expected,
            "QA_UNEXPECTED_FALLBACK");
    ctranslate2::ReplicaPoolConfig config;
    config.num_threads_per_replica=1;
    ct::Whisper decoder(model,config);
    require(decoder.is_multilingual() && decoder.n_mels()==80,"QA_NOT_TINY_MULTILINGUAL");
    telemetry(1);
    classic::TinyLogicalMel mel(len,read,check);
    const auto frames=len/160;
    int n=0, tokens=0;
    for(std::size_t at=0;at<frames;at+=3000) {
        check();
        auto m=mel.window(at,std::min<std::size_t>(3000,frames-at),check);
        ctranslate2::StorageView features({1,80,3000},std::move(m));
        ct::WhisperOptions options; options.beam_size=1; options.max_length=224;
        const auto result=decoder.generate(features,std::vector<std::vector<std::size_t>>{{50258,50266,50359}},options).at(0).get();
        telemetry(2);
        check(); // Native kernel is non-interruptible; discard before returning any result.
        require(result.sequences_ids.size()==1 && result.sequences_ids[0].size()<220,"QA_PACKET_LIMIT");
        n++;
        tokens+=static_cast<int>(result.sequences_ids[0].size());
    }
    check();
    require(tokens>0,"QA_NO_TOKENS");
    return {mode,n,tokens};
}
}
