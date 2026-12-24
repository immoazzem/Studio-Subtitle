#pragma once
#include "classic_balanced_alignment.h"
#include "classic_balanced_committed.h"
#include <optional>

namespace studio::classic {
// CTA2 is a different contract from CTA1: full CTL1 generation is retained,
// but probabilities/path describe only independently recomputed committed text.
// 32-byte little-endian header: magic, CTL length, real frames, flags (1=plan,
// 2=terminal), tentative local seek, accepted text count, probs, path pairs.
template<typename Index>
std::vector<uint8_t> encode_balanced_committed_packet(const std::vector<size_t>& ids,
        float score,float no_speech,size_t frames,const std::optional<BalancedCommittedWindow>& plan,
        const std::vector<std::pair<Index,Index>>& path,const std::vector<float>& probs) {
    if(frames>3000)throw std::invalid_argument("Invalid Classic Balanced committed packet frames.");
    const auto capped=ids.size()+4>=trial::max_tokens;
    const auto ctl=trial::encode(ids,score,no_speech,capped?trial::capped:0);
    uint32_t flags=0,next=0,accepted=0;
    if(capped||frames<2) {
        if(plan||!path.empty()||!probs.empty())
            throw std::invalid_argument("Unexpected Classic Balanced committed plan.");
    } else {
        const auto expected=balanced_committed_window(ids,frames);
        if(!plan||plan->text!=expected.text||plan->pending!=expected.pending||
            plan->next_frame!=expected.next_frame||plan->terminal!=expected.terminal)
            throw std::invalid_argument("Invalid Classic Balanced committed plan.");
        flags=1|(expected.terminal?2:0);
        next=static_cast<uint32_t>(expected.next_frame);
        accepted=static_cast<uint32_t>(expected.text.size());
        if(!accepted) {
            if(!path.empty()||!probs.empty())throw std::invalid_argument("Unexpected Classic Balanced committed alignment.");
        } else require_balanced_alignment(path,probs,accepted,frames);
    }
    std::vector<uint8_t> out;
    trial::u32(out,0x32415443);
    trial::u32(out,static_cast<uint32_t>(ctl.size()));
    trial::u32(out,static_cast<uint32_t>(frames));
    trial::u32(out,flags);
    trial::u32(out,next);
    trial::u32(out,accepted);
    trial::u32(out,static_cast<uint32_t>(probs.size()));
    trial::u32(out,static_cast<uint32_t>(path.size()));
    out.insert(out.end(),ctl.begin(),ctl.end());
    for(auto p:probs)trial::f32(out,p);
    for(const auto& p:path){trial::u32(out,static_cast<uint32_t>(p.first));trial::u32(out,static_cast<uint32_t>(p.second));}
    return out;
}
}
