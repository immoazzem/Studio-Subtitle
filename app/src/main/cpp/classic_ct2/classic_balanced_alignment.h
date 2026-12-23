#pragma once
#include "classic_trial_packet.h"
#include <cmath>
#include <stdexcept>
#include <utility>
#include <vector>

namespace studio::classic {
// CT2 4.8.3's DTW matrix has text_count+1 rows (the last is EOT) and
// floor(unpadded 10 ms frames/2) encoder columns. Validate the complete path,
// never accepting alignment extending into padded audio.
template<typename Index>
void require_balanced_alignment(const std::vector<std::pair<Index,Index>>& path,const std::vector<float>& probs,
        std::size_t text_count,std::size_t frames) {
    const std::size_t cols=frames/2;
    auto invalid=[] {throw std::invalid_argument("Invalid Classic Balanced DTW result.");};
    if(frames<2||frames>3000||text_count==0||text_count>443||probs.size()!=text_count||
       path.empty()||path.size()>text_count+cols) invalid();
    for(float p:probs) if(!std::isfinite(p)||p<0||p>1) invalid();
    if(path.front().first!=0||path.front().second!=0||
       path.back().first!=static_cast<Index>(text_count)||path.back().second!=static_cast<Index>(cols-1)) invalid();
    std::size_t prevRow=0,prevCol=0;
    for(std::size_t i=0;i<path.size();++i) {
        const auto& at=path[i];
        if(at.first<0||at.second<0) invalid();
        const auto row=static_cast<std::size_t>(at.first),col=static_cast<std::size_t>(at.second);
        if(row>text_count||col>=cols||(i&&(row<prevRow||col<prevCol||row-prevRow>1||col-prevCol>1||(row==prevRow&&col==prevCol)))) invalid();
        prevRow=row;prevCol=col;
    }
}

inline std::vector<size_t> balanced_text_tokens(const std::vector<size_t>& generated) {
    if(generated.size()>trial::max_tokens) throw std::invalid_argument("Invalid Classic Balanced token count.");
    std::vector<size_t> text;
    for(auto id:generated) {
        if(id>trial::max_id) throw std::invalid_argument("Invalid Classic Balanced token.");
        if(id<50257) text.push_back(id);
    }
    return text;
}

// CTA1 contains the unchanged CTL1 generation record, finite per-text-token
// probabilities, and exact CT2 DTW coordinates. An omitted path is allowed only
// for capped/no-text/sub-stride input, never as an invented timing.
template<typename Index>
std::vector<std::uint8_t> encode_balanced_aligned_packet(const std::vector<std::uint8_t>& ctl,
        const std::vector<std::pair<Index,Index>>& path,const std::vector<float>& probs,
        std::size_t text_count,std::size_t frames,bool capped) {
    if(ctl.size()<20||ctl.size()>1812||ctl.size()%4||frames>3000)
        throw std::invalid_argument("Invalid Classic Balanced aligned packet.");
    if(capped||!text_count||frames<2) {
        if(!path.empty()||!probs.empty()) throw std::invalid_argument("Unexpected Classic Balanced alignment.");
    } else require_balanced_alignment(path,probs,text_count,frames);
    std::vector<std::uint8_t> out;
    trial::u32(out,0x31415443);
    trial::u32(out,static_cast<std::uint32_t>(ctl.size()));
    trial::u32(out,static_cast<std::uint32_t>(probs.size()));
    trial::u32(out,static_cast<std::uint32_t>(path.size()));
    out.insert(out.end(),ctl.begin(),ctl.end());
    for(auto p:probs) trial::f32(out,p);
    for(const auto& pair:path) {trial::u32(out,static_cast<std::uint32_t>(pair.first));trial::u32(out,static_cast<std::uint32_t>(pair.second));}
    return out;
}
}
