#include "classic_faster_batch.h"
#include <ctranslate2/models/whisper.h>

#include <algorithm>
#include <atomic>
#include <cmath>
#include <exception>
#include <limits>
#include <stdexcept>

namespace studio::classic {
namespace {
constexpr std::size_t max_windows=8, max_samples=480000, bands=80, frames=3000;
constexpr std::size_t stride=bands*frames, hop=160;
constexpr std::size_t context_limit=448;
// The pinned CT2 whisper.cc uses min(max_length/2, max_length - prompt_length).
constexpr std::size_t generation_limit=context_limit/2;
using Check=FasterDecodeSession::Check;
void check(const Check& call){if(call)call();}
class Gate{
public:
    explicit Gate(std::atomic_flag& f):f_(f),held_(!f_.test_and_set(std::memory_order_acquire)){}
    ~Gate(){if(held_)f_.clear(std::memory_order_release);}
    bool held()const{return held_;}
    Gate(const Gate&)=delete;
    Gate& operator=(const Gate&)=delete;
private:
    std::atomic_flag& f_;
    bool held_;
};

ctranslate2::models::WhisperOptions faster_options() {
    // v1.10.4 StableTSASR explicit balanced sensitivity, Japanese transcription.
    // The pinned BatchedInferencePipeline.generate_segment_batched forwards beam_size,
    // patience, length/repetition penalties etc. It NEVER forwards max_initial_timestamp.
    // CT2's 50-timestamp default is therefore retained, not overwritten by Python's unused 0.
    ctranslate2::models::WhisperOptions o;
    o.beam_size=2; o.patience=2.f; o.length_penalty=1.f;
    o.repetition_penalty=1.f; o.no_repeat_ngram_size=0; o.max_length=context_limit;
    o.return_scores=true; o.return_no_speech_prob=true;
    o.suppress_blank=true; o.sampling_temperature=0.f; o.max_initial_timestamp_index=50;
    // Exact pinned large-v2 tokenizer.non_speech_tokens + six control IDs:
    // faster_whisper.transcribe.get_suppressed_tokens(tokenizer,[-1]).
    o.suppress_tokens={1,2,7,8,9,10,14,25,26,27,28,29,31,58,59,60,61,62,63,90,91,92,93,359,503,522,542,
        873,893,902,918,922,931,1350,1853,1982,2460,2627,3246,3253,3268,3536,3846,3961,4183,4667,6585,
        6647,7273,9061,9383,10428,10929,11938,12033,12331,12562,13793,14157,14635,15265,15618,16553,16604,
        18362,18956,20075,21675,22520,26130,26161,26435,28279,29464,31650,32302,32470,36865,42863,47425,
        49870,50254,50258,50358,50359,50360,50361,50362};
    return o;
}

void validate_sensitivity(FasterSensitivity sensitivity){
    switch(sensitivity){
        case FasterSensitivity::Balanced:
        case FasterSensitivity::Conservative:
        case FasterSensitivity::Aggressive: return;
        default: throw std::invalid_argument("Unknown Classic Fast/Faster sensitivity. No profile fallback.");
    }
}

ctranslate2::models::WhisperOptions sensitivity_options(FasterSensitivity sensitivity){
    validate_sensitivity(sensitivity);
    auto o=faster_options(); // Existing balanced-sensitivity options stay byte-for-byte unchanged.
    switch(sensitivity){
        case FasterSensitivity::Balanced: break;
        case FasterSensitivity::Conservative:
            o.beam_size=1; o.patience=1.5f;
            break;
        case FasterSensitivity::Aggressive:
            o.beam_size=5; o.patience=2.5f; o.suppress_blank=false;
            // The pinned BatchedInferencePipeline calls get_suppressed_tokens ONLY
            // for a truthy argument. Explicit [] passes through unchanged: no
            // non-speech or six-special-ID suppression list may be added here.
            o.suppress_tokens.clear();
            break;
        default: throw std::invalid_argument("Unknown Classic Fast/Faster sensitivity.");
    }
    // All profiles use the same independent per-window prompts. The pinned
    // batched constructor forces condition_on_previous_text=False even when
    // the aggressive component requests true. No beam/temperature retries.
    return o;
}
}

FasterSensitivity faster_sensitivity_from_wire(std::int32_t code){
    switch(code){
        case 0: return FasterSensitivity::Balanced;
        case 1: return FasterSensitivity::Conservative;
        case 2: return FasterSensitivity::Aggressive;
        default: throw std::invalid_argument("Unknown Classic Fast/Faster native sensitivity ID.");
    }
}

class FasterDecodeSession::Impl {
public:
    using Whisper=ctranslate2::models::Whisper;
    std::atomic_flag busy=ATOMIC_FLAG_INIT;
    std::unique_ptr<Whisper> model;
    FasterSensitivity sensitivity=FasterSensitivity::Balanced;
};
FasterDecodeSession::FasterDecodeSession(const std::string& path,const Check& c)
    :FasterDecodeSession(path,FasterSensitivity::Balanced,c){}
FasterDecodeSession::FasterDecodeSession(const std::string& path,FasterSensitivity sensitivity,const Check& c)
    :impl_(std::make_unique<Impl>()) {
    check(c);
    validate_sensitivity(sensitivity); // Before any CT2 model construction.
    impl_->sensitivity=sensitivity;
    ctranslate2::ReplicaPoolConfig pool;
    pool.num_threads_per_replica=4;
    const auto precision=ctranslate2::ComputeType::INT8_FLOAT32; // explicit opt-in CPU profile, not default auto selection
    impl_->model=std::make_unique<Impl::Whisper>(path,ctranslate2::Device::CPU,precision,std::vector<int>{0},false,pool);
    check(c);
    if(!impl_->model->is_multilingual()||impl_->model->n_mels()!=bands)
        throw std::invalid_argument("Classic Faster requires the verified multilingual large-v2 bundle.");
    if(impl_->model->get_first_replica().model()->effective_compute_type()!=precision)
        throw std::runtime_error("Classic Faster requires INT8_FLOAT32. No precision fallback.");
}
FasterDecodeSession::~FasterDecodeSession()=default;
bool FasterDecodeSession::try_close(){
    Gate gate(impl_->busy);
    if(!gate.held())return false;
    impl_->model.reset();
    return true;
}
std::vector<FasterRawWindow> FasterDecodeSession::generate(const std::vector<FasterBatchWindow>& in,const Check& c){
    auto full=run(in,c,false);
    std::vector<FasterRawWindow> rows;
    rows.reserve(full.size());
    for(auto& row:full)rows.push_back(std::move(row.raw));
    return rows;
}
std::vector<FasterAlignedWindow> FasterDecodeSession::generate_aligned(const std::vector<FasterBatchWindow>& in,const Check& c){
    return run(in,c,true);
}
std::vector<FasterAlignedWindow> FasterDecodeSession::run(const std::vector<FasterBatchWindow>& in,const Check& c,bool align){
    Gate gate(impl_->busy);
    if(!gate.held())throw std::logic_error("Classic Faster session is busy.");
    if(!impl_->model)throw std::logic_error("Classic Faster session is closed.");
    check(c);
    if(in.empty()||in.size()>max_windows)throw std::invalid_argument("Classic Faster needs 1–8 decoder windows.");
    std::uint64_t next=in.front().offset_samples;
    for(const auto& w:in) {
        check(c);
        if(w.offset_samples!=next||w.pcm.empty()||w.pcm.size()>max_samples||
            w.pcm.size()>std::numeric_limits<std::uint64_t>::max()-next)
            throw std::invalid_argument("Invalid Classic Faster compacted input geometry.");
        next+=w.pcm.size();
    }
    std::vector<float> mel_data;
    mel_data.reserve(in.size()*stride);
    for(const auto& w:in) {
        check(c);
        auto mel=faster_input_mel(w.pcm,c);
        mel_data.insert(mel_data.end(),mel.begin(),mel.end());
    }
    check(c);
    // CT2 receives a single [N,80,3000] tensor and N independent copies of the initial prompt.
    // Do not iterate Balanced's per-window generate(). There is no previous-window prompt context.
    ctranslate2::StorageView features({static_cast<int>(in.size()),80,3000},mel_data);
    auto encoded=impl_->model->encode(features,false).get();
    check(c);
    std::vector<std::vector<std::size_t>> prompts(in.size(),{50258,50266,50359});
    auto futures=impl_->model->generate(encoded,std::move(prompts),sensitivity_options(impl_->sensitivity));
    std::vector<ctranslate2::models::WhisperGenerationResult> generation;
    generation.reserve(futures.size());
    std::exception_ptr failure;
    // Drain all submitted work before unlocking the owner, even if one future failed.
    for(auto& f:futures) {
        try {generation.push_back(f.get());}
        catch(...) {if(!failure)failure=std::current_exception();}
    }
    if(failure)std::rethrow_exception(failure);
    check(c);
    if(generation.size()!=in.size())throw std::invalid_argument("Classic Faster returned an incomplete batch.");
    std::vector<FasterAlignedWindow> result;
    result.reserve(in.size());
    for(std::size_t i=0;i<in.size();++i) {
        check(c);
        auto& g=generation[i];
        if(g.scores.size()!=1||g.sequences_ids.size()!=1||!std::isfinite(g.scores[0])||
            !std::isfinite(g.no_speech_prob)||g.no_speech_prob<0||g.no_speech_prob>1)
            throw std::invalid_argument("Invalid Classic Faster generation metadata.");
        auto& ids=g.sequences_ids.front();
        if(ids.size()>generation_limit||std::any_of(ids.begin(),ids.end(),[](size_t id){return id>51864;}))
            throw std::invalid_argument("Invalid Classic Faster token extent.");
        const auto count=ids.size();
        // With length_penalty=1.0 the desktop restores cumulative score then divides by seq_len+1.
        const float average=static_cast<float>((static_cast<double>(g.scores[0])*count)/(count+1.0));
        if(!std::isfinite(average))throw std::invalid_argument("Invalid Classic Faster average score.");
        result.push_back({{in[i].offset_samples,in[i].pcm.size(),std::move(ids),g.scores[0],average,
                           g.no_speech_prob,count>=generation_limit},{},{},{}});
    }
    check(c);
    if(!align)return result;
    const std::vector<std::size_t> start_sequence{50258,50266,50359};
    std::vector<std::vector<std::size_t>> text;
    std::vector<std::size_t> extents;
    text.reserve(result.size());extents.reserve(result.size());
    for(auto& row:result){
        check(c);
        row.plan=plan_faster_alignment(row.raw);
        text.push_back(row.plan.text);
        extents.push_back(row.plan.frames);
    }
    // Same encoded activation, *all* aligned text lists, exact upstream rounded extents and width 7.
    auto jobs=impl_->model->align(encoded,start_sequence,std::move(text),std::move(extents),7);
    std::vector<ctranslate2::models::WhisperAlignmentResult> aligned;
    aligned.reserve(jobs.size());
    failure=nullptr;
    for(auto& job:jobs){
        try {aligned.push_back(job.get());}
        catch(...) {if(!failure)failure=std::current_exception();}
    }
    if(failure)std::rethrow_exception(failure);
    check(c);
    if(aligned.size()!=result.size())throw std::invalid_argument("Incomplete Classic Faster DTW batch.");
    for(std::size_t i=0;i<result.size();++i){
        check(c);
        auto& out=result[i];
        auto& actual=aligned[i];
        const auto n=out.plan.text.size(),cols=out.plan.frames/2;
        auto invalid=[](){throw std::invalid_argument("Invalid Classic Faster DTW result.");};
        if(actual.text_token_probs.size()!=n||std::any_of(actual.text_token_probs.begin(),actual.text_token_probs.end(),
              [](float p){return !std::isfinite(p)||p<0||p>1;}))invalid();
        auto& path=actual.alignments;
        if(n==0&&path.empty())continue; // no invented words for EOT-only result
        if(path.empty()||path.size()>n+cols||path.front().first!=0||path.front().second!=0||
           path.back().first!=static_cast<decltype(path.back().first)>(n)||
           path.back().second!=static_cast<decltype(path.back().second)>(cols-1))invalid();
        std::size_t pr=0,pc=0;
        for(std::size_t k=0;k<path.size();++k){
            check(c);
            const auto [r0,c0]=path[k];
            if(r0<0||c0<0)invalid();
            auto r=static_cast<std::size_t>(r0),col=static_cast<std::size_t>(c0);
            if(r>n||col>=cols||(k&&(r<pr||col<pc||r-pr>1||col-pc>1||(r==pr&&col==pc))))invalid();
            out.path.emplace_back(r,col);pr=r;pc=col;
        }
        out.probabilities=std::move(actual.text_token_probs);
    }
    check(c);
    return result; // compacted-time raw DTW; still no restored timestamps or stable-ts subtitle.

}
}
