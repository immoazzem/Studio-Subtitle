#pragma once
#include <future>
#include <string>
#include <vector>
namespace ctranslate2 {
enum class Device { CPU };
enum class ComputeType { FLOAT32, INT8_FLOAT32 };
struct ReplicaPoolConfig { int num_threads_per_replica=0; };
struct StorageView { bool encoded=false; StorageView(std::initializer_list<int>,const std::vector<float>&) {} };
namespace models {
struct WhisperOptions {
    size_t beam_size=5,no_repeat_ngram_size=0,max_length=448,max_initial_timestamp_index=50;
    float patience=1,length_penalty=1,repetition_penalty=1;
    bool return_scores=false,return_no_speech_prob=false,suppress_blank=true;
    std::vector<int> suppress_tokens={-1};
};
struct WhisperGenerationResult {
    std::vector<std::vector<size_t>> sequences_ids;
    std::vector<float> scores;
    float no_speech_prob=0;
};
struct WhisperAlignmentResult {
    std::vector<std::pair<int,int>> alignments;
    std::vector<float> text_token_probs;
};
struct Model { ComputeType type; ComputeType effective_compute_type() const { return type; } };
struct Replica { Model m; const Model* model() const { return &m; } };
inline ComputeType requested=ComputeType::FLOAT32, effective=ComputeType::FLOAT32;
inline bool force_float=false;
inline int threads=0, constructions=0, generations=0, encodes=0, alignments=0;
inline bool generate_encoded=false, align_encoded=false;
inline std::vector<size_t> aligned_prompt, aligned_text, aligned_frames;
inline int aligned_width=0;
inline WhisperGenerationResult fake_generation{{{50364,10,11,50370}},{-.1f},.2f};
inline WhisperAlignmentResult fake_alignment{{{0,0},{0,1},{1,1},{2,2},{2,3}},{.5f,.9f}};
inline std::vector<size_t> captured_prompt;
inline WhisperOptions captured_options;
struct Whisper {
    Replica replica;
    Whisper(const std::string&,Device,ComputeType compute,const std::vector<int>&,bool,
            const ReplicaPoolConfig& pool) {
        ++constructions; requested=compute; threads=pool.num_threads_per_replica;
        effective=force_float?ComputeType::FLOAT32:compute; replica.m.type=effective;
    }
    bool is_multilingual() const { return true; }
    size_t n_mels() const { return 80; }
    const Replica& get_first_replica() const { return replica; }
    std::vector<std::future<WhisperGenerationResult>> generate(const StorageView& f,
        std::vector<std::vector<size_t>> prompts,WhisperOptions options) {
        ++generations; generate_encoded=f.encoded; captured_prompt=prompts.at(0); captured_options=options;
        std::promise<WhisperGenerationResult> p;
        auto future=p.get_future(); p.set_value(fake_generation);
        std::vector<std::future<WhisperGenerationResult>> results;
        results.emplace_back(std::move(future)); return results;
    }
    std::future<StorageView> encode(const StorageView& f,bool) {
        ++encodes;
        auto out=f;out.encoded=true;
        std::promise<StorageView> p;auto future=p.get_future();p.set_value(out);return future;
    }
    std::vector<std::future<WhisperAlignmentResult>> align(const StorageView& f,
        std::vector<size_t> prompt,std::vector<std::vector<size_t>> texts,std::vector<size_t> frames,int width) {
        ++alignments;align_encoded=f.encoded;aligned_prompt=std::move(prompt);aligned_text=texts.at(0);
        aligned_frames=std::move(frames);aligned_width=width;
        std::promise<WhisperAlignmentResult> p;auto future=p.get_future();p.set_value(fake_alignment);
        std::vector<std::future<WhisperAlignmentResult>> out;out.emplace_back(std::move(future));return out;
    }
};
}
}
