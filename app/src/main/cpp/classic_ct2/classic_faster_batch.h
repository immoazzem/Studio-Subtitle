#pragma once
#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
#include <utility>
#include <vector>

namespace studio::classic {

/** One already-packed, contiguous window on the speech-only timeline. */
struct FasterBatchWindow {
    std::uint64_t offset_samples;
    std::vector<float> pcm;
};
struct FasterRawWindow {
    std::uint64_t offset_samples;
    std::size_t sample_count;
    std::vector<std::size_t> ids;
    float score, avg_logprob, no_speech_prob;
    bool generation_limit_reached;
};

struct FasterTimestampSegment {
    double start, end;
    std::vector<std::size_t> tokens;
};
struct FasterAlignmentPlan {
    std::uint64_t seek_frame; // Python int(compacted offset seconds * 100)
    std::size_t frames; // BatchedInferencePipeline uses ceil(duration) * 100!
    std::vector<FasterTimestampSegment> segments;
    std::vector<std::size_t> text, deferred_text;
};
struct FasterAlignedWindow {
    FasterRawWindow raw;
    FasterAlignmentPlan plan;
    std::vector<std::pair<std::size_t,std::size_t>> path;
    std::vector<float> probabilities;
};
FasterAlignmentPlan plan_faster_alignment(const FasterRawWindow& raw);

std::vector<float> faster_input_mel(const std::vector<float>& pcm,
                                    const std::function<void()>& checkpoint={});

/** Explicit Stable-TS sensitivity for native CT2 batched Japanese QA. */
enum class FasterSensitivity { Balanced=0, Conservative=1, Aggressive=2 };
FasterSensitivity faster_sensitivity_from_wire(std::int32_t code);

/**
 * Stage-only Japanese Classic Fast/Faster CPU QA. Existing constructor remains
 * the explicit previously verified balanced-sensitivity path.
 * Caller must acquire the exact large-v2 bundle with the existing verified model
 * cache/lease before opening; never accepts unverified download or alternate weights.
 * Existing QA JNI opens the balanced constructor only; new profiles remain
 * unexposed until independent actual-model comparison. Raw results are NOT subtitles.
 */
class FasterDecodeSession final {
public:
    using Check=std::function<void()>;
    FasterDecodeSession(const std::string& verified_model, const Check& checkpoint={});
    FasterDecodeSession(const std::string& verified_model,FasterSensitivity sensitivity,const Check& checkpoint={});
    ~FasterDecodeSession();
    FasterDecodeSession(const FasterDecodeSession&)=delete;
    FasterDecodeSession& operator=(const FasterDecodeSession&)=delete;
    std::vector<FasterRawWindow> generate(const std::vector<FasterBatchWindow>& windows, const Check& checkpoint={});
    std::vector<FasterAlignedWindow> generate_aligned(const std::vector<FasterBatchWindow>& windows, const Check& checkpoint={});
    // Same thread-safe idle-close contract as the existing Classic native sessions.
    bool try_close();
private:
    std::vector<FasterAlignedWindow> run(const std::vector<FasterBatchWindow>& windows, const Check& checkpoint, bool align);
    class Impl;
    std::unique_ptr<Impl> impl_;
};

}
