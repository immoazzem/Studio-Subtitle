#pragma once
#include "classic_mel.h"
#include "classic_trial_packet.h"
#include <cmath>
#include <stdexcept>
#include <vector>

namespace studio::classic {
// One bounded, normalized 16 kHz clip. Pad actual audio before Mel extraction,
// rather than padding feature columns (the existing Tiny preview behavior).
inline constexpr std::size_t balanced_max_samples = 480000;
inline std::vector<float> balanced_window_mel(const std::vector<float>& pcm,const std::function<void()>& check) {
    if(check) check();
    if(pcm.size()<16 || pcm.size()>balanced_max_samples)
        throw std::invalid_argument("Classic Balanced PCM must fit a 30-second window.");
    for(std::size_t i=0;i<pcm.size();++i) {
        if((i&4095)==0 && check) check();
        if(!std::isfinite(pcm[i]) || std::abs(pcm[i])>1.0f)
            throw std::invalid_argument("Invalid normalized Classic Balanced PCM.");
    }
    auto padded=pcm;
    padded.resize(balanced_max_samples,0.0f);
    return tiny_log_mel(padded.data(),padded.size(),check);
}

inline std::vector<std::uint8_t> encode_balanced_window(
    const std::vector<std::vector<std::size_t>>& sequences,const std::vector<float>& scores,float no_speech_prob) {
    if(sequences.size()!=1 || scores.size()!=1)
        throw std::invalid_argument("Invalid Classic Balanced hypothesis count.");
    const auto& ids=sequences.front();
    return trial::encode(ids,scores.front(),no_speech_prob,ids.size()+4>=trial::max_tokens ? trial::capped : 0);
}
}
