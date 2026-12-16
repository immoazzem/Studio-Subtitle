#include "classic_mel.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <complex>
#include <limits>
#include <stdexcept>

namespace studio::classic {
namespace {
constexpr int nfft = 400;
constexpr int hop = 160;
constexpr int bins = nfft / 2 + 1;
constexpr int bands = 80;
constexpr int modelFrames = 3000;
constexpr int maxSamples = hop * modelFrames;
constexpr double pi = 3.14159265358979323846264338327950288;
using Complex = std::complex<double>;

struct MelWeight { int bin; float weight; };
struct Tables {
    std::array<Complex, nfft> twiddle;
    std::array<float, nfft> hann;
    std::array<std::vector<MelWeight>, bands> filters;

    Tables() {
        for (int n = 0; n < nfft; ++n) {
            const double angle = 2 * pi * n / nfft;
            twiddle[n] = {std::cos(angle), -std::sin(angle)};
            hann[n] = static_cast<float>(0.5 - 0.5 * std::cos(angle));
        }
        std::array<double, bands + 2> edges{};
        for (int i = 0; i < bands + 2; ++i) {
            const double mel = 45.245640471924965 * i / (bands + 1);
            edges[i] = mel < 15 ? 200.0 / 3.0 * mel
                                : 1000 * std::exp(std::log(6.4) / 27 * (mel - 15));
        }
        for (int b = 0; b < bands; ++b) {
            const auto lo = edges[b], mid = edges[b+1], hi = edges[b+2];
            for (int k = 0; k < bins; ++k) {
                const double hz = 40 * k;
                const double weight = std::min((hz-lo)/(mid-lo), (hi-hz)/(hi-mid)) * (2/(hi-lo));
                if (weight > 0) filters[b].push_back({k,static_cast<float>(weight)});
            }
        }
    }
};

const Tables& tables() {
    static const Tables initialized;
    return initialized;
}

void fft(const float* x, int stride, Complex* out, int length, const Tables& table) {
    if (length == 1) {
        out[0] = {*x, 0};
        return;
    }
    const int radix = length % 2 == 0 ? 2 : 5;
    const int sub = length / radix;
    for (int j = 0; j < radix; ++j) fft(x + j * stride, stride * radix, out + j * sub, sub, table);
    const int unit = nfft / length;
    for (int k = 0; k < sub; ++k) {
        std::array<Complex, 5> v;
        for (int j = 0; j < radix; ++j) v[j] = out[j * sub + k];
        for (int m = 0; m < radix; ++m) {
            const int index = k + m * sub;
            Complex sum = v[0];
            for (int j = 1; j < radix; ++j) sum += v[j] * table.twiddle[(index * j * unit) % nfft];
            out[index] = sum;
        }
    }
}

std::array<float, bands> frame_logs(const std::array<float, nfft>& window, const Tables& table) {
    std::array<Complex, nfft> spectrum{};
    std::array<float, bins> power{};
    std::array<float, bands> logs{};
    fft(window.data(), 1, spectrum.data(), nfft, table);
    for (int k = 0; k < bins; ++k) {
        const float re = static_cast<float>(spectrum[k].real());
        const float im = static_cast<float>(spectrum[k].imag());
        const float magnitude = std::hypot(re, im);
        power[k] = magnitude * magnitude;
    }
    for (int b = 0; b < bands; ++b) {
        float p = 0;
        for (auto w : table.filters[b]) p += w.weight * power[w.bin];
        const float l = std::log10(std::max(1e-10f, p));
        logs[b] = l;
    }
    return logs;
}

std::int64_t reflect(std::int64_t index, std::int64_t length) {
    const auto period = 2 * (length - 1);
    const auto mod = (index % period + period) % period;
    return mod < length ? mod : period - mod;
}
}

std::vector<float> tiny_log_mel(
    const float* pcm, std::size_t samples, const std::function<void()>& checkCancelled) {
    if (!pcm || samples == 0 || samples > maxSamples) {
        throw std::invalid_argument("Expected 1–480,000 mono 16 kHz samples");
    }
    for (std::size_t j = 0; j < samples; ++j) {
        if (checkCancelled && (j & 4095) == 0) checkCancelled();
        if (!std::isfinite(pcm[j]) || std::abs(pcm[j]) > 1) {
            throw std::invalid_argument("Expected finite normalized PCM");
        }
    }
    const auto& table = tables();
    const int input = static_cast<int>(samples);
    const int padded = input + hop;
    // Faster-Whisper pads PCM by 160 first, then reflect-centers the STFT.
    // It discards the final STFT column, then computes one peak for all
    // retained columns, including the 3001st possible column before model trim.
    const int frames = padded / hop;
    const int stored = std::min(modelFrames, frames);
    std::vector<float> mel(bands * modelFrames, 0);
    std::array<float, nfft> window{};
    float peak = -std::numeric_limits<float>::infinity();

    for (int t = 0; t < frames; ++t) {
        if (checkCancelled && (t & 7) == 0) checkCancelled();
        for (int i = 0; i < nfft; ++i) {
            const auto sample = reflect(t * hop + i - nfft / 2, padded);
            window[i] = (sample < input ? pcm[sample] : 0.f) * table.hann[i];
        }
        const auto logs = frame_logs(window, table);
        for (int b = 0; b < bands; ++b) {
            peak = std::max(peak, logs[b]);
            if (t < stored) mel[b * modelFrames + t] = logs[b];
        }
    }
    for (int b = 0; b < bands; ++b) {
        if (checkCancelled) checkCancelled();
        for (int t = 0; t < stored; ++t) {
            float& value = mel[b * modelFrames + t];
            value = (std::max(value, peak - 8.f) + 4.f) / 4.f;
        }
    }
    return mel;
}
TinyLogicalMel::TinyLogicalMel(std::int64_t samples, Reader read, const std::function<void()>& checkCancelled)
    : samples_(samples), frames_(0), read_(std::move(read)), peak_(-std::numeric_limits<float>::infinity()) {
    if (samples_ <= 0 || samples_ > std::numeric_limits<std::int64_t>::max() / 4 || !read_) {
        throw std::invalid_argument("Invalid logical PCM source.");
    }
    frames_ = samples_ / hop + 1;
    visit(0, frames_, [this](std::int64_t, const float* values) {
        for (int b = 0; b < bands; ++b) peak_ = std::max(peak_, values[b]);
    }, checkCancelled);
}

void TinyLogicalMel::visit(std::int64_t begin, std::int64_t end, const Visit& action,
                           const std::function<void()>& check) const {
    const auto& table = tables();
    constexpr int tile = 64;
    for (auto first = begin; first < end;) {
        if (check) check();
        const auto next = std::min(end, first + tile);
        const auto left = first * hop - nfft / 2;
        const auto right = (next - 1) * hop + nfft / 2;
        auto lo = samples_;
        std::int64_t hi = -1;
        for (auto x = left; x < right; ++x) {
            const auto at = reflect(x, samples_ + hop);
            if (at < samples_) { lo = std::min(lo, at); hi = std::max(hi, at); }
        }
        const auto length = hi < lo ? 0 : static_cast<int>(hi - lo + 1);
        if (length > tile * hop + nfft) throw std::logic_error("Unexpected PCM tile extent.");
        const auto data = length ? read_(lo, length) : std::vector<float>{};
        if (data.size() != static_cast<std::size_t>(length)) throw std::runtime_error("Incomplete logical PCM read.");
        for (float sample : data) {
            if (!std::isfinite(sample) || std::abs(sample) > 1) throw std::invalid_argument("Expected finite normalized PCM");
        }
        std::array<float, nfft> frame{};
        for (auto t = first; t < next; ++t) {
            if (check && ((t - first) & 7) == 0) check();
            for (int j = 0; j < nfft; ++j) {
                const auto at = reflect(t * hop + j - nfft / 2, samples_ + hop);
                frame[j] = (at < samples_ ? data.at(static_cast<std::size_t>(at - lo)) : 0.f) * table.hann[j];
            }
            const auto values = frame_logs(frame, table);
            action(t, values.data());
        }
        first = next;
    }
}

std::vector<float> TinyLogicalMel::window(std::int64_t startFrame, int frameCount,
                                          const std::function<void()>& checkCancelled) const {
    if (checkCancelled) checkCancelled();
    if (startFrame < 0 || startFrame > frames_ || frameCount < 0 || frameCount > modelFrames ||
        frameCount > frames_ - startFrame) {
        throw std::invalid_argument("Invalid logical feature window.");
    }
    std::vector<float> result(bands * modelFrames, 0);
    visit(startFrame, startFrame + frameCount, [&](std::int64_t frame, const float* values) {
        for (int b = 0; b < bands; ++b) {
            result[b * modelFrames + static_cast<std::size_t>(frame - startFrame)] =
                (std::max(values[b], peak_ - 8.f) + 4.f) / 4.f;
        }
    }, checkCancelled);
    return result;
}
}
