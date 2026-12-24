#include "classic_faster_batch.h"
#include <algorithm>
#include <cmath>
#include <stdexcept>

namespace studio::classic {
FasterAlignmentPlan plan_faster_alignment(const FasterRawWindow& w){
    constexpr std::size_t timestamp=50364,eot=50257,max_id=51864;
    if(w.sample_count==0||w.sample_count>480000||w.generation_limit_reached||w.ids.size()>=224||
       w.offset_samples>(std::uint64_t{1}<<53)-480000||
       std::any_of(w.ids.begin(),w.ids.end(),[](size_t id){return id>max_id;}))
        throw std::invalid_argument("Invalid or capped Classic Faster raw alignment input.");
    const double offset=w.offset_samples/16000.0;
    const double duration=w.sample_count/16000.0;
    FasterAlignmentPlan result{static_cast<std::uint64_t>(offset*100),
                               static_cast<std::size_t>(std::ceil(duration)*100),{},{},{}};
    const auto time=[&](std::size_t id){return offset+(id-timestamp)*.02;};
    const auto slice=[&](std::size_t lo,std::size_t hi,double start,double end){
        if(lo>hi||hi>w.ids.size()||!std::isfinite(start)||!std::isfinite(end)||end<start)
            throw std::invalid_argument("Invalid Classic Faster timestamp slice.");
        FasterTimestampSegment s{start,end,{w.ids.begin()+lo,w.ids.begin()+hi}};
        for(auto id:s.tokens)if(id<eot)result.text.push_back(id);
        result.segments.push_back(std::move(s));
    };
    // Faithful batched use of _split_segments_by_timestamps. The returned seek
    // advance is *not* used by BatchedInferencePipeline (unlike Balanced).
    // Do not invent timings for its deliberately omitted unfinished final text.
    const auto n=w.ids.size();
    const bool single_end=n>=2&&w.ids[n-2]<timestamp&&w.ids[n-1]>=timestamp;
    std::vector<std::size_t> cuts;
    for(std::size_t i=1;i<n;++i)if(w.ids[i]>=timestamp&&w.ids[i-1]>=timestamp)cuts.push_back(i);
    if(!cuts.empty()){
        if(single_end)cuts.push_back(n);
        std::size_t last=0;
        for(auto cut:cuts){
            if(cut<=last||w.ids[last]<timestamp||w.ids[cut-1]<timestamp)
                throw std::invalid_argument("Invalid Classic Faster paired timestamp slice.");
            slice(last,cut,time(w.ids[last]),time(w.ids[cut-1]));
            last=cut;
        }
        for(std::size_t i=last;i<n;++i)if(w.ids[i]<eot)result.deferred_text.push_back(w.ids[i]);
    }else{
        double end=offset+duration;
        auto it=std::find_if(w.ids.rbegin(),w.ids.rend(),[&](size_t id){return id>=timestamp;});
        if(it!=w.ids.rend()&&*it!=timestamp)end=time(*it);
        slice(0,n,offset,end);
    }
    return result;
}
}
