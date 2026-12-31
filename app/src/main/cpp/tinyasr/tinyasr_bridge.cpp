#include "tinyasr_bridge.h"
#include <cmath>
#include <cstring>
#include <limits>
#include <stdexcept>
#include <utility>

namespace studio_tinyasr {
namespace {
void require(bool good, const char* message) {
    if (!good) throw std::runtime_error(message);
}
std::runtime_error detailed(const char* prefix, const char* detail) {
    // Native diagnostics are bounded. JNI translates them as ASCII below.
    return std::runtime_error(std::string(prefix) + (detail[0] ? ": " + std::string(detail) : ""));
}
}
Handle Bridge::unique_handle() {
    require(last_ < std::numeric_limits<Handle>::max(), "TinyASR handle space exhausted");
    return ++last_;
}
Bridge::File& Bridge::checked_file(Handle id) {
    const auto found = files_.find(id);
    require(found != files_.end(), "TinyASR session handle is closed or invalid");
    return found->second;
}
Handle Bridge::open(const std::string& asr, const std::string& vad, int threads) {
    std::lock_guard<std::mutex> lock(mutex_);
    require(tinyasr_version() == 10, "TinyASR library API v10 required");
    require(!asr.empty() && !vad.empty() && asr.find('\0') == std::string::npos &&
            vad.find('\0') == std::string::npos, "Invalid TinyASR model path");
    require(threads >= 1 && threads <= 16, "Invalid TinyASR thread count");
    char error[512]{};
    OwnedModel model(tinyasr_load_file(asr.c_str(), vad.c_str(), error, sizeof(error)));
    error[sizeof(error)-1] = '\0';
    if (!model) throw detailed("TinyASR model load failed", error);
    tinyasr_set_threads(model.get(), static_cast<uint32_t>(threads));
    const auto id = unique_handle();
    models_.emplace(id, std::move(model));
    return id;
}
Handle Bridge::new_file(Handle id) {
    std::lock_guard<std::mutex> lock(mutex_);
    const auto found = models_.find(id);
    require(found != models_.end(), "TinyASR model handle is closed or invalid");
    char error[512]{};
    OwnedFile file(tinyasr_file_new(found->second.get(), "ja", 4, error, sizeof(error)));
    error[sizeof(error)-1] = '\0';
    if (!file) throw detailed("TinyASR could not start Japanese file recognition", error);
    const auto handle = unique_handle();
    files_.emplace(handle, File{id, std::move(file), false});
    return handle;
}
void Bridge::push(Handle id, const float* pcm, size_t count) {
    std::lock_guard<std::mutex> lock(mutex_);
    auto& file = checked_file(id);
    require(!file.finished, "TinyASR session is already finished");
    require(count <= MAX_PCM_SAMPLES && (count == 0 || pcm), "Invalid TinyASR PCM chunk size");
    for(size_t i = 0; i < count; ++i)
        require(std::isfinite(pcm[i]) && pcm[i] >= -1.0f && pcm[i] <= 1.0f, "Invalid TinyASR PCM sample");
    if (count) tinyasr_file_push(file.native.get(), pcm, count);
}
std::optional<std::string> Bridge::next(Handle id) {
    std::lock_guard<std::mutex> lock(mutex_);
    auto& file = checked_file(id);
    const char* json = tinyasr_file_next(file.native.get());
    if (!json) return std::nullopt;
    const size_t len = strnlen(json, MAX_PIECE_BYTES + 1);
    require(len > 0 && len <= MAX_PIECE_BYTES, "Invalid TinyASR result size");
    // Returned text belongs to the native object until its next call. Copy it
    // unchanged, including join=true and standard UTF-8, while still locked.
    return std::string(json,len);
}
void Bridge::finish(Handle id) {
    std::lock_guard<std::mutex> lock(mutex_);
    auto& file = checked_file(id);
    if (!file.finished) {
        tinyasr_file_finish(file.native.get());
        file.finished = true;
    }
}
void Bridge::close_file(Handle id) {
    std::lock_guard<std::mutex> lock(mutex_);
    require(files_.erase(id) == 1, "TinyASR session handle is closed or invalid");
}
void Bridge::close_model(Handle id) {
    std::lock_guard<std::mutex> lock(mutex_);
    require(models_.find(id) != models_.end(), "TinyASR model handle is closed or invalid");
    for (const auto& entry : files_)
        require(entry.second.owner != id, "TinyASR model still owns an open session");
    models_.erase(id);
}
}
