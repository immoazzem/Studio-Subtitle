#pragma once

#include "tinyasr.h"
#include <cstddef>
#include <cstdint>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <unordered_map>

namespace studio_tinyasr {
constexpr size_t MAX_PCM_SAMPLES = 160000; // at most 10 s of 16 kHz mono PCM per push
constexpr std::size_t MAX_PIECE_BYTES = 16 * 1024 * 1024;
using Handle = std::int64_t;

struct ModelDeleter {
    void operator()(tinyasr_models* p) const noexcept { tinyasr_free(p); }
};
struct FileDeleter {
    void operator()(tinyasr_file* p) const noexcept { tinyasr_file_free(p); }
};
using OwnedModel = std::unique_ptr<tinyasr_models, ModelDeleter>;
using OwnedFile = std::unique_ptr<tinyasr_file, FileDeleter>;

// Serialize access to one independent engine. Handles are never raw pointers.
// Files are always destroyed before models and a model cannot be closed early.
class Bridge {
public:
    Handle open(const std::string& asr_path, const std::string& vad_path, int threads);
    Handle new_file(Handle model);
    void push(Handle file, const float* pcm, size_t count);
    std::optional<std::string> next(Handle file);
    void finish(Handle file);
    void close_file(Handle file);
    void close_model(Handle model);
private:
    struct File { Handle owner; OwnedFile native; bool finished = false; };
    File& checked_file(Handle id);
    Handle unique_handle();
    std::mutex mutex_;
    Handle last_ = 0;
    std::unordered_map<Handle,OwnedModel> models_;
    std::unordered_map<Handle,File> files_;
};
}
