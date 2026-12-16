#pragma once

#include <ctranslate2/models/whisper.h>
#include <atomic>
#include <cmath>
#include <functional>
#include <memory>
#include <stdexcept>
#include <string>
#include <vector>

namespace studio::classic {
// In-process owner object, not an opaque JNI handle. A multithreaded caller must
// retain its owning shared_ptr for each method call; never destroy while borrowed.
// CT2 4.8.3 generate() has no abort hook: check between phases, not while waiting.
class TinyDecodeSession final {
public:
    using Check = std::function<void()>;

    TinyDecodeSession(const std::string& model, const Check& check) {
        checkpoint(check);
        ctranslate2::ReplicaPoolConfig pool;
        pool.num_threads_per_replica = 1;
        engine_ = std::make_unique<ctranslate2::models::Whisper>(
            model, ctranslate2::Device::CPU, ctranslate2::ComputeType::FLOAT32, std::vector<int>{0}, false, pool);
        checkpoint(check);
        if (!engine_->is_multilingual() || engine_->n_mels() != 80) {
            throw std::invalid_argument("Classic CT2 Tiny needs its multilingual checkpoint.");
        }
    }

    ctranslate2::models::WhisperGenerationResult decode(
        const std::vector<float>& mel, const std::vector<size_t>& prompt,
        const ctranslate2::models::WhisperOptions& options, const Check& check) {
        Gate gate(busy_);
        if (!gate.held()) throw std::logic_error("Classic CT2 session is busy.");
        if (!engine_) throw std::logic_error("Classic CT2 session is closed.");
        checkpoint(check);
        if (mel.size() != 80 * 3000 || prompt.empty() || prompt.size() > 448 || options.max_length > 448 ||
            options.max_length == 0) throw std::invalid_argument("Invalid Classic CT2 decode input.");
        for (const auto id : prompt) {
            if (id > 51864) throw std::invalid_argument("Invalid Classic CT2 prompt token.");
        }
        // Model input uses finite normalized log-Mel values, never control/storage sentinels.
        for (size_t i = 0; i < mel.size(); ++i) {
            if ((i & 4095) == 0) checkpoint(check);
            if (!std::isfinite(mel[i])) throw std::invalid_argument("Invalid Classic CT2 features.");
        }
        ctranslate2::StorageView features({1, 80, 3000}, mel);
        checkpoint(check);
        auto result = engine_->generate(features, std::vector<std::vector<size_t>>{prompt}, options).at(0).get();
        checkpoint(check);
        return result;
    }

    // Idempotent when idle. False means the model was not touched and remains open.
    bool try_close() {
        Gate gate(busy_);
        if (!gate.held()) return false;
        engine_.reset();
        return true;
    }

private:
    class Gate final {
    public:
        explicit Gate(std::atomic_flag& state) noexcept : state_(state), held_(!state_.test_and_set(std::memory_order_acquire)) {}
        ~Gate() { if (held_) state_.clear(std::memory_order_release); }
        Gate(const Gate&) = delete;
        Gate& operator=(const Gate&) = delete;
        bool held() const noexcept { return held_; }
    private:
        std::atomic_flag& state_;
        bool held_;
    };
    static void checkpoint(const Check& check) { if (check) check(); }
    std::atomic_flag busy_ = ATOMIC_FLAG_INIT;
    std::unique_ptr<ctranslate2::models::Whisper> engine_;
};
}

