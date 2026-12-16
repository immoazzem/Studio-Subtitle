#pragma once
#include <string>
#include <vector>

namespace studio::classic {
// ONLY for the sha256-verified pinned Systran Tiny vocabulary, not a generic tokenizer.
// No arbitrary text encode/prompt. UTF-8 output bytes can span across token boundaries.
std::string decode_tiny_text_bytes(const std::string& vocab_path, const std::vector<int>& text_ids);

struct TimestampedSpan {
    int start_ms;
    int end_ms;
    std::vector<int> text_ids;
};

// Only genuine complete timestamp-bounded slices; leave unfinished tail for the
// future long-form seeker. Does not extrapolate, align words, or shift by scene offset.
std::vector<TimestampedSpan> tiny_closed_spans(const std::vector<int>& ids, int available_ms);
}
