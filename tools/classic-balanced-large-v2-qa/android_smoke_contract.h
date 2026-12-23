#pragma once
#include <algorithm>
#include <cmath>
#include <cstddef>
#include <cstdint>
#include <stdexcept>
#include <utility>
#include <vector>

namespace studio_qa {
constexpr size_t frame_count=900;
constexpr size_t feature_count=80*3000;

inline bool valid_features(const std::vector<float>& mel) {
    return mel.size()==feature_count && std::all_of(mel.begin(),mel.end(),
        [](float v){return std::isfinite(v);});
}
inline bool valid_timestamps(const std::vector<size_t>& times) {
    return times.size()>=2 && std::is_sorted(times.begin(),times.end())
        && times.back()<=frame_count/2;
}
template<typename Index>
bool valid_alignment(const std::vector<std::pair<Index, Index>>& pairs,
                     const std::vector<float>& probs, size_t text_count) {
    if (!text_count || probs.size()!=text_count || pairs.empty()
        || !std::is_sorted(pairs.begin(),pairs.end())) return false;
    if (!std::all_of(probs.begin(),probs.end(),[](float p){
        return std::isfinite(p)&&p>=0&&p<=1;})) return false;
    for (const auto& p:pairs) {
        if (p.first<0 || p.second<0 || static_cast<size_t>(p.first)>text_count
            || static_cast<size_t>(p.second)>frame_count/2) return false;
    }
    if (pairs.front().first!=0 || static_cast<size_t>(pairs.back().first)!=text_count) return false;
    for (size_t i=1; i<pairs.size(); ++i) {
        if (pairs[i].first-pairs[i-1].first>1) return false;
        if (pairs[i].second<pairs[i-1].second) return false;
    }
    return true;
}
struct WordGroup { size_t token_begin, token_end; size_t start_ms, end_ms; double probability; };
// Groups use exact tokenizer-supplied text token counts; EOT is a boundary only.
// Each timestamp is the first DTW frame of its token row (20 ms per encoder frame).
template<typename Index>
std::vector<WordGroup> map_word_groups(const std::vector<std::pair<Index,Index>>& pairs, const std::vector<float>& probs, const std::vector<size_t>& group_lengths) {
    const size_t n=probs.size();
    if (!valid_alignment(pairs,probs,n) || group_lengths.empty()) throw std::invalid_argument("invalid alignment or groups");
    std::vector<size_t> jumps(n+1);
    for (size_t i=0;i<pairs.size();++i) {
        if (i==0 || pairs[i].first!=pairs[i-1].first) jumps[static_cast<size_t>(pairs[i].first)]=static_cast<size_t>(pairs[i].second)*20;
    }
    std::vector<WordGroup> out;
    size_t begin=0;
    for (size_t len:group_lengths) {
        if (!len || len>n-begin) throw std::invalid_argument("invalid word size");
        const size_t end=begin+len;
        double sum=0;
        for(size_t k=begin;k<end;++k) sum+=probs[k];
        out.push_back({begin,end,jumps[begin],jumps[end],sum/static_cast<double>(len)});
        begin=end;
    }
    if(begin!=n) throw std::invalid_argument("unmapped text tokens");
    return out;
}
}
