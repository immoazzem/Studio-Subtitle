#pragma once

#include <cstddef>
#include <cstdint>
#include <functional>
#include <vector>

namespace studio::classic {
// CT2 multilingual Tiny only: mono normalized 16 kHz, at most 30 seconds.
// Row-major [80,3000]. checkCancelled may throw and is never called from a worker thread.
// No resampling, VAD, clip seek, prompt history, or unbounded audio copies here.
std::vector<float> tiny_log_mel(
    const float* pcm, std::size_t samples,
    const std::function<void()>& checkCancelled = {});
/** Immutable logical clip. First pass computes the global peak; each bounded request
 * recomputes only its frames. Reader must hold a stable 16k mono normalized snapshot.
 */
class TinyLogicalMel {
public:
    using Reader = std::function<std::vector<float>(std::int64_t start, int count)>;
    TinyLogicalMel(std::int64_t samples, Reader read, const std::function<void()>& checkCancelled = {});
    std::int64_t frames() const noexcept { return frames_; }
    // Requests a real logical frame count (<=3000), then zero-pads to row-major [80,3000].
    // Caller decides whether to include the final feature column in the requested extent.
    std::vector<float> window(std::int64_t startFrame, int frameCount,
                              const std::function<void()>& checkCancelled = {}) const;
private:
    using Visit = std::function<void(std::int64_t, const float*)>;
    void visit(std::int64_t begin, std::int64_t end, const Visit& action,
               const std::function<void()>& check) const;
    std::int64_t samples_;
    std::int64_t frames_;
    Reader read_;
    float peak_;
};
}
