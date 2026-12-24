#pragma once
#include "classic_faster_batch.h"
#include "classic_trial_packet.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <cstring>
#include <stdexcept>
#include <vector>

namespace studio::classic {
// FST1 is a separate bounded whole-QA-batch wire contract, never CTL1/CTA2.
constexpr uint32_t faster_packet_magic=0x31545346;
constexpr size_t faster_packet_max_bytes=262144, faster_packet_max_samples=120*16000;
namespace faster_wire {
inline void u64(std::vector<uint8_t>& out,uint64_t v){
    for(unsigned shift=0;shift<64;shift+=8)out.push_back((v>>shift)&0xff);
}
inline void f64(std::vector<uint8_t>& out,double x){
    static_assert(sizeof(double)==sizeof(uint64_t),"Requires binary64");
    uint64_t n;std::memcpy(&n,&x,sizeof(n));u64(out,n);
}
inline void ids(std::vector<uint8_t>& out,const std::vector<size_t>& x){
    if(x.size()>=224||std::any_of(x.begin(),x.end(),[](size_t id){return id>51864;}))
        throw std::invalid_argument("Invalid Faster packet token extent.");
    trial::u32(out,static_cast<uint32_t>(x.size()));
    for(auto id:x)trial::u32(out,static_cast<uint32_t>(id));
}
inline bool same_segments(const std::vector<FasterTimestampSegment>& a,const std::vector<FasterTimestampSegment>& b){
    if(a.size()!=b.size())return false;
    for(size_t i=0;i<a.size();i++)if(a[i].start!=b[i].start||a[i].end!=b[i].end||a[i].tokens!=b[i].tokens)return false;
    return true;
}
inline void alignment(const FasterAlignedWindow& w){
    const auto n=w.plan.text.size(),cols=w.plan.frames/2;
    const auto invalid=[](){throw std::invalid_argument("Invalid Faster packet alignment.");};
    if(w.probabilities.size()!=n||std::any_of(w.probabilities.begin(),w.probabilities.end(),[](float p){
        return !std::isfinite(p)||p<0||p>1;}))invalid();
    if(n==0&&w.path.empty())return;
    if(w.path.empty()||w.path.size()>n+cols||w.path.front()!=std::make_pair(size_t(0),size_t(0))||
        w.path.back()!=std::make_pair(n,cols-1))invalid();
    auto prev=w.path.front();
    for(size_t i=0;i<w.path.size();i++){
        const auto p=w.path[i];
        if(p.first>n||p.second>=cols||(i&&(p.first<prev.first||p.second<prev.second||
            p.first-prev.first>1||p.second-prev.second>1||p==prev)))invalid();
        prev=p;
    }
}
}

inline std::vector<uint8_t> encode_faster_packet(const std::vector<FasterAlignedWindow>& rows){
    using trial::u32;using trial::f32;using faster_wire::u64;using faster_wire::f64;
    if(rows.empty()||rows.size()>8)throw std::invalid_argument("Invalid Faster packet window count.");
    std::vector<uint8_t> out;out.reserve(8192);
    u32(out,faster_packet_magic);u32(out,0);u32(out,static_cast<uint32_t>(rows.size()));u32(out,0);
    uint64_t next=0;
    for(const auto& w:rows){
        const auto& r=w.raw;const auto& p=w.plan;
        if(r.offset_samples!=next||!r.sample_count||r.sample_count>480000||r.sample_count>faster_packet_max_samples-next||
           r.generation_limit_reached||r.ids.size()>=224||!std::isfinite(r.score)||!std::isfinite(r.avg_logprob)||
           !std::isfinite(r.no_speech_prob)||r.no_speech_prob<0||r.no_speech_prob>1||
           r.avg_logprob!=static_cast<float>(static_cast<double>(r.score)*r.ids.size()/(r.ids.size()+1.0)))
            throw std::invalid_argument("Invalid Faster packet batch geometry or metadata.");
        next+=r.sample_count;
        const auto expected=plan_faster_alignment(r);
        if(p.seek_frame!=expected.seek_frame||p.frames!=expected.frames||p.text!=expected.text||
            p.deferred_text!=expected.deferred_text||!faster_wire::same_segments(p.segments,expected.segments))
            throw std::invalid_argument("Invalid Faster packet raw timestamp partition.");
        faster_wire::alignment(w);
        u64(out,r.offset_samples);u32(out,static_cast<uint32_t>(r.sample_count));
        f32(out,r.score);f32(out,r.avg_logprob);f32(out,r.no_speech_prob);u32(out,0);
        faster_wire::ids(out,r.ids);
        u64(out,p.seek_frame);u32(out,static_cast<uint32_t>(p.frames));
        u32(out,static_cast<uint32_t>(p.segments.size()));
        for(const auto& seg:p.segments){
            f64(out,seg.start);f64(out,seg.end);faster_wire::ids(out,seg.tokens);
        }
        faster_wire::ids(out,p.text);faster_wire::ids(out,p.deferred_text);
        u32(out,static_cast<uint32_t>(w.probabilities.size()));for(auto prob:w.probabilities)f32(out,prob);
        u32(out,static_cast<uint32_t>(w.path.size()));
        for(const auto& pair:w.path){u32(out,static_cast<uint32_t>(pair.first));u32(out,static_cast<uint32_t>(pair.second));}
    }
    if(out.size()>faster_packet_max_bytes)throw std::invalid_argument("Faster packet exceeds its bound.");
    for(unsigned i=0;i<4;i++)out[4+i]=(static_cast<uint32_t>(out.size())>>(8*i))&0xff;
    return out;
}
}
