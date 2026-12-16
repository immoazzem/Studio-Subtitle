#pragma once

#include <cstddef>
#include <functional>
#include <vector>

namespace studio::classic {
// CT2 multilingual Tiny only: mono normalized 16 kHz, at most 30 seconds.
// Row-major [80,3000]. checkCancelled may throw and is never called from a worker thread.
// No resampling, VAD, clip seek, prompt history, or unbounded audio copies here.
std::vector<float> tiny_log_mel(
    const float* pcm, std::size_t samples,
    const std::function<void()>& checkCancelled = {});
}
