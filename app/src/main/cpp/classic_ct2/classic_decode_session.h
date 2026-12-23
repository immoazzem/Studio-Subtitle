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
namespace detail {
enum class DecodeProfile { Tiny, BalancedLargeV2 };
// In-process owner object, not an opaque JNI handle. A multithreaded caller must
// retain its owning shared_ptr for each method call; never destroy while borrowed.
// CT2 4.8.3 generate() has no abort hook: check between phases, not while waiting.
class ClassicDecodeSession {
public:
    using Check = std::function<void()>;

    ClassicDecodeSession(const std::string& model, const Check& check, DecodeProfile profile) {
        if (profile != DecodeProfile::Tiny && profile != DecodeProfile::BalancedLargeV2)
            throw std::invalid_argument("Unknown Classic CT2 decode profile.");
        const bool balanced = profile == DecodeProfile::BalancedLargeV2;
        checkpoint(check);
        ctranslate2::ReplicaPoolConfig pool;
        pool.num_threads_per_replica = balanced ? 4 : 1;
        const auto compute = balanced ? ctranslate2::ComputeType::INT8_FLOAT32 : ctranslate2::ComputeType::FLOAT32;
        engine_ = std::make_unique<ctranslate2::models::Whisper>(
            model, ctranslate2::Device::CPU, compute, std::vector<int>{0}, false, pool);
        checkpoint(check);
        if (!engine_->is_multilingual() || engine_->n_mels() != 80) {
            throw std::invalid_argument(balanced ? "Classic Balanced needs its multilingual large-v2 checkpoint." : "Classic CT2 Tiny needs its multilingual checkpoint.");
        }
        if (balanced && engine_->get_first_replica().model()->effective_compute_type() != compute) {
            throw std::runtime_error("Classic Balanced requires effective INT8_FLOAT32; no precision fallback.");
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
} // namespace detail

// Existing Tiny entry and caller-supplied options; do not alter the default JNI route.
class TinyDecodeSession final : private detail::ClassicDecodeSession {
public:
    using Check = detail::ClassicDecodeSession::Check;
    TinyDecodeSession(const std::string& model, const Check& check)
        : ClassicDecodeSession(model, check, detail::DecodeProfile::Tiny) {}
    using detail::ClassicDecodeSession::decode;
    using detail::ClassicDecodeSession::try_close;
};

// Native decode stage for a future opt-in Balanced path. The caller MUST verify
// the pinned large-v2 bundle before construction. This is not a complete desktop
// pipeline: temperature fallback, seek, word alignment, and export are separate.
class BalancedDecodeSession final : private detail::ClassicDecodeSession {
public:
    using Check = detail::ClassicDecodeSession::Check;
    BalancedDecodeSession(const std::string& model, const Check& check)
        : ClassicDecodeSession(model, check, detail::DecodeProfile::BalancedLargeV2) {}
    ctranslate2::models::WhisperGenerationResult decode(const std::vector<float>& mel, const Check& check) {
        ctranslate2::models::WhisperOptions opt;
        opt.beam_size = 2;
        opt.patience = 1.2f;
        opt.length_penalty = 1.0f;
        opt.repetition_penalty = 1.5f;
        opt.no_repeat_ngram_size = 3;
        opt.max_length = 448;
        opt.return_scores = true;
        opt.return_no_speech_prob = true;
        opt.suppress_blank = true;
        opt.max_initial_timestamp_index = 50;
        // Verified pinned large-v2 config default equals the desktop 88-ID set.
        opt.suppress_tokens = {-1};
        return ClassicDecodeSession::decode(mel, {50258, 50266, 50359}, opt, check);
    }
    using detail::ClassicDecodeSession::try_close;
};
} // namespace studio::classic
