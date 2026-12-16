#include "classic_tokenizer.h"

#include <array>
#include <fstream>
#include <stdexcept>

namespace studio::classic {
namespace {
constexpr int eot = 50257;
constexpr int timestamp_start = 50364;
constexpr int timestamp_end = 51864;

bool is_timestamp(int id) { return id >= timestamp_start && id <= timestamp_end; }

std::array<int, 324> byte_alphabet() {
    std::array<int, 324> reverse;
    reverse.fill(-1);
    int next = 256;
    for (int b = 0; b < 256; ++b) {
        const bool visible = (b >= 33 && b <= 126) || (b >= 161 && b <= 172) || b >= 174;
        reverse[visible ? b : next++] = b;
    }
    return reverse;
}
}

std::string decode_tiny_text_bytes(const std::string& vocab_path, const std::vector<int>& text_ids) {
    if (text_ids.size() > 448) throw std::invalid_argument("Token count exceeds decoder context");
    if (text_ids.empty()) return {};
    std::ifstream vocab(vocab_path, std::ios::binary | std::ios::ate);
    if (vocab.tellg() != 459861) throw std::invalid_argument("Unexpected Tiny vocabulary file length");
    vocab.seekg(0);
    std::vector<std::string> lines;
    lines.reserve(51865);
    std::string s;
    while (std::getline(vocab, s)) lines.push_back(s);
    if (vocab.bad() || lines.size() != 51865) throw std::invalid_argument("Unexpected Tiny vocabulary format");
    const auto alphabet = byte_alphabet();
    std::string output;
    for (int id : text_ids) {
        if (id < 0 || id >= eot) throw std::invalid_argument("Expected only Tiny text token IDs");
        const auto& token = lines[id];
        for (std::size_t i = 0; i < token.size();) {
            const auto first = static_cast<unsigned char>(token[i++]);
            int code = first;
            if (first >= 0xC2 && first <= 0xDF) {
                if (i == token.size()) throw std::invalid_argument("Truncated ByteLevel character");
                const auto second = static_cast<unsigned char>(token[i++]);
                if ((second & 0xC0) != 0x80) throw std::invalid_argument("Malformed ByteLevel character");
                code = ((first & 0x1F) << 6) | (second & 0x3F);
            }
            if (code >= static_cast<int>(alphabet.size()) || alphabet[code] < 0 || first >= 0xE0 ||
                (first >= 0x80 && first <= 0xC1)) {
                throw std::invalid_argument("Invalid ByteLevel character");
            }
            output.push_back(static_cast<char>(alphabet[code]));
        }
    }
    return output;
}

std::vector<TimestampedSpan> tiny_closed_spans(const std::vector<int>& ids, int available_ms) {
    if (ids.size() > 448 || available_ms <= 0 || available_ms > 30000) {
        throw std::invalid_argument("Invalid Tiny window extent");
    }
    std::vector<TimestampedSpan> spans;
    int start = -1;
    std::vector<int> pending;
    for (int id : ids) {
        if (is_timestamp(id)) {
            const int time = (id - timestamp_start) * 20;
            if (start >= 0 && !pending.empty()) {
                if (time > start && time <= available_ms && (spans.empty() || start >= spans.back().end_ms)) {
                    spans.push_back({start, time, std::move(pending)});
                }
                pending.clear();
                start = -1;
            } else {
                start = time;
            }
        } else if (id >= 0 && id < eot) {
            if (start >= 0) pending.push_back(id);
        } else {
            throw std::invalid_argument("Unexpected control token");
        }
    }
    return spans;
}
}
