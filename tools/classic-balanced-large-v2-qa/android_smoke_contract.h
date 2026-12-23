#pragma once
#include <algorithm>
#include <cmath>
#include <cstddef>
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
    for (size_t i=1; i<pairs.size(); ++i) {
        if (pairs[i].second<pairs[i-1].second) return false;
    }
    return true;
}
}
