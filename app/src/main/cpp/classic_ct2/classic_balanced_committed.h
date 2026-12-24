#pragma once
#include "classic_trial_packet.h"
#include <functional>
#include <stdexcept>
#include <vector>

namespace studio::classic {
// Separate QA-only committed-window plan. next_frame is local and tentative:
// desktop can replace it with the last word end for a nonterminal generation.
// The full generated hypothesis is retained independently by the caller.
struct BalancedCommittedWindow {
    std::vector<size_t> text;
    std::vector<size_t> pending;
    size_t next_frame;
    bool terminal;
};

inline BalancedCommittedWindow balanced_committed_window(const std::vector<size_t>& ids,
        size_t frames,const std::function<void()>& check={}) {
    constexpr size_t timestamp=50364, eot=50257;
    if(check)check();
    if(frames<2 || frames>3000 || ids.size()>trial::max_tokens)
        throw std::invalid_argument("Invalid Classic Balanced committed window extent.");
    auto is_time=[](size_t id){return id>=timestamp;};
    auto frame=[](size_t id){return (id-timestamp)*2;};
    // Real native QA reproduced a terminal timestamp 40ms beyond a short
    // final window. Keep that raw token, but only this bounded last endpoint;
    // full real DTW and later measured output must never extend into padding.
    constexpr size_t terminal_overhang_frames=4;
    const bool terminal=ids.size()>=2 && !is_time(ids[ids.size()-2]) && is_time(ids.back());
    std::vector<size_t> cuts;
    size_t prev=0;
    bool saw_time=false;
    for(size_t i=0;i<ids.size();++i) {
        if(check)check();
        const auto id=ids[i];
        if(id>trial::max_id || (id>=eot && !is_time(id)))
            throw std::invalid_argument("Invalid Classic Balanced committed token.");
        if(is_time(id)) {
            const auto f=frame(id);
            const bool final_overhang=terminal&&i+1==ids.size()&&f>frames&&f-frames<=terminal_overhang_frames;
            if((f>frames&&!final_overhang) || (saw_time && f<prev))
                throw std::invalid_argument("Invalid Classic Balanced committed timestamps.");
            saw_time=true;prev=f;
            if(i && is_time(ids[i-1]))cuts.push_back(i);
        }
    }
    size_t next=frames, accepted=ids.size();
    if(!cuts.empty()) {
        if(terminal)cuts.push_back(ids.size());
        size_t from=0;
        for(size_t to:cuts) {
            if(check)check();
            if(to<=from || !is_time(ids[from]) || !is_time(ids[to-1]))
                throw std::invalid_argument("Invalid Classic Balanced committed segment boundaries.");
            bool text=false;
            for(size_t i=from;i<to;++i)text|=ids[i]<eot;
            if(text && frame(ids[to-1])<=frame(ids[from]))
                throw std::invalid_argument("Invalid Classic Balanced zero-duration committed text.");
            from=to;
        }
        accepted=from;
        if(!terminal) {
            next=frame(ids[accepted-1]);
            if(!next || next>frames)throw std::invalid_argument("Classic Balanced committed seek did not advance.");
        }
    }
    BalancedCommittedWindow out{{},{},next,terminal};
    for(size_t i=0;i<ids.size();++i) {
        if(check)check();
        if(ids[i]<eot)(i<accepted?out.text:out.pending).push_back(ids[i]);
    }
    if(check)check();
    return out;
}
}

