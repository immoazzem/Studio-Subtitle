#include "classic_faster_batch.h"
#include <ctranslate2/models/whisper.h>
#include <iostream>
#include <stdexcept>
#include <cmath>

using namespace studio::classic;
using namespace ctranslate2;
using namespace ctranslate2::models;
int main(){
    int failures=0;
    auto expect=[&](bool x,const char* n){std::cout<<(x?"PASS ":"FAIL ")<<n<<"\n";failures+=!x;};
    auto rejects=[](auto f){try{f();return false;}catch(const std::exception&){return true;}};
    const auto raw=[](std::uint64_t offset,std::size_t samples,std::vector<size_t> ids,bool capped=false){
        return FasterRawWindow{offset,samples,std::move(ids),-.1f,-.09f,.2f,capped};
    };
    // Fractional offset preserved for original segment boundaries, integer seek distinct.
    auto p=plan_faster_alignment(raw(465921,292832,{50364,41,50374,50374,42,50384,50384,43}));
    expect(p.frames==1900&&p.seek_frame==2912,"pinned ceil whole-second batched DTW extent and truncated seek");
    expect(p.segments.size()==2&&p.text==std::vector<size_t>({41,42})&&p.deferred_text==std::vector<size_t>({43}),
           "timestamp pairs commit only measured slices and disclose unfinished text");
    expect(p.segments[0].start==465921/16000.0&&p.segments[1].end==465921/16000.0+20*.02,
           "fractional compacted offset kept in raw segment range");
    p=plan_faster_alignment(raw(161,1001,{50364,41,50374,50374,42,50384}));
    expect(p.segments.size()==2&&p.deferred_text.empty()&&p.text==std::vector<size_t>({41,42}),
           "single final timestamp commits tail through final token");
    p=plan_faster_alignment(raw(161,1001,{41,42}));
    expect(p.segments.size()==1&&p.segments[0].start==161/16000.0&&
           p.segments[0].end==161/16000.0+1001/16000.0&&p.frames==100,
           "no timestamps uses exact sample duration; no fabricated boundary");
    p=plan_faster_alignment(raw(0,161,{50364,41,50374}));
    expect(p.segments.front().end==.2&&p.text==std::vector<size_t>({41}),
           "no consecutive timestamps uses final timestamp even beyond true extent, raw only");
    expect(rejects([&]{plan_faster_alignment(raw(0,161,{50364,41,50374},true));}),"do not align capped raw generation");
    expect(rejects([&]{plan_faster_alignment(raw(0,161,{50374,41,50364,50364}));}),"reject reversed raw boundaries");
    expect(rejects([&]{plan_faster_alignment(raw(0,161,{41,50364,50365}));}),"reject invalid timestamp-pair slice start");

    const std::vector<FasterBatchWindow> in{{0,std::vector<float>(16001,.1f)},{16001,std::vector<float>(479999,.2f)}};
    FasterDecodeSession session("verified-test-model");
    auto rows=session.generate_aligned(in);
    expect(encodes==1&&generations==1&&alignments==1&&align_encoded,
           "single encoded activation reused once for genuine batched alignment");
    expect(captured_align_frames==std::vector<size_t>({200,3000})&&aligned_width==7&&
           captured_align_prompt==std::vector<size_t>({50258,50266,50359}),"batched rounded extents and exact DTW prompt/window parameters");
    expect(captured_align_text==std::vector<std::vector<size_t>>({{10,11},{11,11}}),"alignment sees text tokens from each committed segment list");
    expect(rows.size()==2&&rows[0].raw.offset_samples==0&&rows[1].raw.offset_samples==16001&&
           rows[0].path.back()==std::make_pair<size_t,size_t>(2,99)&&rows[1].path.back()==std::make_pair<size_t,size_t>(2,1499),
           "per-window DTW result and raw geometry attached");
    invalid_alignment=true;
    expect(rejects([&]{session.generate_aligned(in);}),"reject broken DTW path without partial result");
    invalid_alignment=false;missing_alignment=true;
    expect(rejects([&]{session.generate_aligned(in);}),"reject incomplete raw alignment batch");
    missing_alignment=false;
    int align_before=alignments;
    expect(rejects([&]{session.generate_aligned(in,[&]{if(alignments>align_before)throw std::runtime_error("cancel");});}),
           "post-align cancellation cannot publish partial words");
    align_before=alignments;
    auto plain=session.generate(in);
    expect(plain.size()==2&&alignments==align_before,"existing generate path remains raw-only");
    return failures!=0;
}
