#pragma once
#include <future>
#include <string>
#include <vector>
namespace ctranslate2 {
enum class Device { CPU };
enum class ComputeType { FLOAT32, INT8_FLOAT32 };
struct ReplicaPoolConfig { int num_threads_per_replica=0; };
struct StorageView { StorageView(std::initializer_list<int>,const std::vector<float>&) {} };
namespace models {
struct WhisperOptions {
    size_t beam_size=5,no_repeat_ngram_size=0,max_length=448,max_initial_timestamp_index=50;
    float patience=1,length_penalty=1,repetition_penalty=1;
    bool return_scores=false,return_no_speech_prob=false,suppress_blank=true;
    std::vector<int> suppress_tokens={-1};
};
struct WhisperGenerationResult {};
struct Model { ComputeType type; ComputeType effective_compute_type() const { return type; } };
struct Replica { Model m; const Model* model() const { return &m; } };
inline ComputeType requested=ComputeType::FLOAT32, effective=ComputeType::FLOAT32;
inline bool force_float=false;
inline int threads=0, constructions=0, generations=0;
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
    std::vector<std::future<WhisperGenerationResult>> generate(const StorageView&,
        std::vector<std::vector<size_t>> prompts,WhisperOptions options) {
        ++generations; captured_prompt=prompts.at(0); captured_options=options;
        std::promise<WhisperGenerationResult> p;
        auto f=p.get_future(); p.set_value({});
        std::vector<std::future<WhisperGenerationResult>> results;
        results.emplace_back(std::move(f)); return results;
    }
};
}
}
