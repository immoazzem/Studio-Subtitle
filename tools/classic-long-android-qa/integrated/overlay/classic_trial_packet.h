#pragma once

#include <cmath>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <vector>

namespace studio::classic::trial {
constexpr std::uint32_t wire_magic = 0x314c5443; // ASCII CTL1
constexpr std::uint32_t max_tokens = 448;
constexpr std::uint32_t max_id = 51864;
constexpr std::uint32_t capped = 1;
constexpr std::uint32_t no_speech = 2;

inline void u32(std::vector<std::uint8_t>& bytes, std::uint32_t n) {
    for (unsigned shift = 0; shift < 32; shift += 8) bytes.push_back((n >> shift) & 0xff);
}
inline void f32(std::vector<std::uint8_t>& bytes, float x) {
    static_assert(sizeof(float) == sizeof(std::uint32_t), "Requires binary32");
    std::uint32_t n;
    std::memcpy(&n, &x, sizeof(n));
    u32(bytes, n);
}
inline std::vector<std::uint8_t> encode(
    const std::vector<std::size_t>& ids, float score, float no_speech_prob, std::uint32_t flags) {
    if (ids.size() > max_tokens || (flags & ~(capped | no_speech)) || flags == (capped | no_speech) ||
        !std::isfinite(score) || !std::isfinite(no_speech_prob) || no_speech_prob < 0 || no_speech_prob > 1) {
        throw std::invalid_argument("Invalid Classic trial result");
    }
    std::vector<std::uint8_t> out;
    out.reserve(20 + 4 * ids.size());
    u32(out, wire_magic);
    u32(out, flags);
    u32(out, static_cast<std::uint32_t>(ids.size()));
    f32(out, score);
    f32(out, no_speech_prob);
    for (auto id : ids) {
        if (id > max_id) throw std::invalid_argument("Invalid Classic trial token");
        u32(out, static_cast<std::uint32_t>(id));
    }
    return out;
}
}
