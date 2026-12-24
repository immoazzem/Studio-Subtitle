#pragma once
#include <cstddef>
#include <cstdint>
#include <functional>
#include <memory>
#include <string>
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

std::vector<float> faster_input_mel(const std::vector<float>& pcm,
                                    const std::function<void()>& checkpoint={});

/**
 * Stage-only default Japanese Classic Faster (balanced sensitivity) CPU QA.
 * Caller must acquire the exact large-v2 bundle with the existing verified model
 * cache/lease before opening; never accepts unverified download or alternate weights.
 * This class has no public app/JNI entry yet. Raw token results are NOT subtitles.
 */
class FasterDecodeSession final {
public:
    using Check=std::function<void()>;
    FasterDecodeSession(const std::string& verified_model, const Check& checkpoint={});
    ~FasterDecodeSession();
    FasterDecodeSession(const FasterDecodeSession&)=delete;
    FasterDecodeSession& operator=(const FasterDecodeSession&)=delete;
    std::vector<FasterRawWindow> generate(const std::vector<FasterBatchWindow>& windows, const Check& checkpoint={});
    // Same thread-safe idle-close contract as the existing Classic native sessions.
    bool try_close();
private:
    class Impl;
    std::unique_ptr<Impl> impl_;
};

}
