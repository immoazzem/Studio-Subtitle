#pragma once
// Independent CT2 transport fake for batch contract tests only. Not used to build the Android package.
#include <cstddef>
#include <future>
#include <initializer_list>
#include <limits>
#include <string>
#include <vector>
namespace ctranslate2 {
enum class Device {CPU};
enum class ComputeType {FLOAT32,INT8_FLOAT32};
struct ReplicaPoolConfig {int num_threads_per_replica=0;};
inline int encodes=0,generations=0,threads=0,alignments=0;
inline bool align_encoded=false,invalid_alignment=false,missing_alignment=false;
inline std::vector<size_t> captured_align_prompt,captured_align_frames;
inline std::vector<std::vector<size_t>> captured_align_text;
inline int aligned_width=0;
inline std::vector<int> captured_shape;
inline std::vector<std::vector<size_t>> captured_prompts;
inline bool generate_encoded=false,force_float=false,missing_result=false,
    invalid_score=false,too_many_tokens=false,generation_limit=false;
inline ComputeType requested=ComputeType::FLOAT32;
struct StorageView {
    std::vector<int> shape;
    bool encoded=false;
    StorageView(std::initializer_list<int> dims,const std::vector<float>& values):shape(dims) {
        if(static_cast<size_t>(shape[0])*shape[1]*shape[2]!=values.size()) throw std::logic_error("bad shape");
    }
};
namespace models {
struct WhisperOptions {
    size_t beam_size=5,max_length=448,no_repeat_ngram_size=0,max_initial_timestamp_index=50;
    float patience=1,length_penalty=1,repetition_penalty=1,sampling_temperature=1;
    bool return_scores=false,return_no_speech_prob=false,suppress_blank=true;
    std::vector<int> suppress_tokens={-1};
};
inline WhisperOptions captured_options;
struct WhisperGenerationResult {
    std::vector<std::vector<size_t>> sequences_ids;
    std::vector<float> scores;
    float no_speech_prob=0;
};
struct WhisperAlignmentResult {
    std::vector<std::pair<int,int>> alignments;
    std::vector<float> text_token_probs;
};
struct Model { ComputeType t; ComputeType effective_compute_type()const{return t;} };
struct Replica {Model m;const Model* model()const{return &m;}};
struct Whisper {
    Replica replica;
    Whisper(const std::string&,Device,ComputeType compute,const std::vector<int>&,bool,const ReplicaPoolConfig& pool){
        requested=compute;threads=pool.num_threads_per_replica;
        replica.m.t=force_float?ComputeType::FLOAT32:compute;
    }
    bool is_multilingual()const{return true;}
    size_t n_mels()const{return 80;}
    const Replica& get_first_replica()const{return replica;}
    std::future<StorageView> encode(const StorageView& f,bool) {
        ++encodes;captured_shape=f.shape;auto out=f;out.encoded=true;
        std::promise<StorageView> p;p.set_value(std::move(out));return p.get_future();
    }
    std::vector<std::future<WhisperGenerationResult>> generate(const StorageView& f,
            std::vector<std::vector<size_t>> prompts,WhisperOptions options) {
        ++generations;generate_encoded=f.encoded;captured_options=std::move(options);
        captured_prompts=std::move(prompts);
        std::vector<std::future<WhisperGenerationResult>> results;
        size_t count=captured_prompts.size();
        if(missing_result)--count;
        for(size_t i=0;i<count;++i){
            WhisperGenerationResult r{{{50364,10+i,11,50370}}, {-.1f*static_cast<float>(i+1)}, .99f};
            if(invalid_score)r.scores[0]=std::numeric_limits<float>::quiet_NaN();
            if(too_many_tokens||generation_limit)r.sequences_ids[0].resize(too_many_tokens?225:224,50);
            std::promise<WhisperGenerationResult> p;p.set_value(std::move(r));results.emplace_back(p.get_future());
        }
        return results;
    }
    std::vector<std::future<WhisperAlignmentResult>> align(const StorageView& f,
      std::vector<size_t> prompt,std::vector<std::vector<size_t>> text,std::vector<size_t> frames,int width){
        ++alignments;align_encoded=f.encoded;captured_align_prompt=std::move(prompt);
        captured_align_text=text;captured_align_frames=frames;aligned_width=width;
        std::vector<std::future<WhisperAlignmentResult>> out;
        auto count=text.size();if(missing_alignment)--count;
        for(size_t j=0;j<count;++j){
            WhisperAlignmentResult row;
            for(size_t i=0;i<=text[j].size();++i)row.alignments.emplace_back(static_cast<int>(i),0);
            for(size_t i=1;i<frames[j]/2;++i)row.alignments.emplace_back(static_cast<int>(text[j].size()),static_cast<int>(i));
            row.text_token_probs.resize(text[j].size(),.8f);
            if(invalid_alignment)row.alignments.pop_back();
            std::promise<WhisperAlignmentResult> p;p.set_value(std::move(row));out.emplace_back(p.get_future());
        }
        return out;
    }
};
}
}
