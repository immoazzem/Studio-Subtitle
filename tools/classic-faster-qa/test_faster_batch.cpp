#include "classic_faster_batch.h"
#include "classic_mel.h"
#include <ctranslate2/models/whisper.h>
#include <algorithm>
#include <cmath>
#include <iostream>
#include <limits>
#include <stdexcept>

using namespace studio::classic;
using namespace ctranslate2;
using namespace ctranslate2::models;
int main() {
    int failures=0;
    auto expect=[&](bool x,const char* name){std::cout<<(x?"PASS ":"FAIL ")<<name<<"\n";failures+=!x;};
    auto rejects=[](auto action){try{action();return false;}catch(const std::exception&){return true;}};
    const auto check=[]{};
    // The batch feature path MUST trim the extra real frame, and use feature-zero padding,
    // not Balanced's pad-to-30-seconds PCM. 161 samples yields exactly one real feature frame.
    const std::vector<float> pcm(161,.2f);
    auto at=faster_input_mel(pcm,check);
    expect(at.size()==80*3000,"one window: exact CT2 shape");
    const auto tiny=tiny_log_mel(pcm.data(),pcm.size(),check);
    bool equal=true,pad=true,different=false;
    for(size_t b=0;b<80;++b) {
        equal&=std::abs(at[b*3000]-tiny[b*3000])<3e-6f;
        different|=tiny[b*3000+1]!=at[b*3000+1];
        for(size_t t=1;t<3000;++t)pad&=at[b*3000+t]==0;
    }
    expect(equal&&pad&&different,"drop last feature frame, preserve original peak, pad features with literal zero");
    expect(rejects([&]{faster_input_mel({},check);}),"empty rejected");
    auto bad=pcm;bad[0]=std::numeric_limits<float>::quiet_NaN();
    expect(rejects([&]{faster_input_mel(bad,check);}),"non-finite PCM rejected");
    expect(rejects([&]{faster_input_mel(std::vector<float>(480001),check);}),"overlong PCM rejected, never truncated");
    auto shortmel=faster_input_mel({0.3f},check);
    expect(std::all_of(shortmel.begin(),shortmel.end(),[](float v){return v==0;}),"subframe window all zero after pinned final-frame trim");

    std::vector<FasterBatchWindow> windows{{0,pcm},{161,std::vector<float>(480,.1f)}};
    FasterDecodeSession session("verified-test-model",check);
    expect(requested==ComputeType::INT8_FLOAT32&&threads==4,"explicit Android QA precision and threads");
    auto r=session.generate(windows,check);
    expect(encodes==1&&generations==1&&captured_shape==std::vector<int>{2,80,3000}&&generate_encoded,
           "both windows encoded together and exactly one batch generation, never sequential calls");
    expect(captured_prompts==std::vector<std::vector<size_t>>(2,{50258,50266,50359}),
           "one independent Japanese transcription timestamp prompt per window");
    const auto& o=captured_options;
    expect(o.beam_size==2&&o.patience==2.f&&o.length_penalty==1.f&&o.repetition_penalty==1.f&&
           o.no_repeat_ngram_size==0&&o.max_length==448&&o.sampling_temperature==0.f&&o.max_initial_timestamp_index==50,
           "default Faster generation settings, distinct from Balanced");
    expect(o.return_scores&&o.return_no_speech_prob&&o.suppress_blank&&o.suppress_tokens.size()==88,
           "return raw scores and silence probability; verified explicit default suppression");
    expect(r.size()==2&&r[0].offset_samples==0&&r[0].sample_count==161&&r[1].offset_samples==161&&r[1].sample_count==480&&
           r[0].ids[1]==10&&r[1].ids[1]==11,"result index and source geometry stay attached");
    expect(std::abs(r[0].avg_logprob-(-.08f))<1e-6&&std::abs(r[1].avg_logprob-(-.16f))<1e-6,
           "desktop averaged logprob, no threshold-based dropping");
    expect(!r[0].generation_limit_reached&&!r[1].generation_limit_reached,"raw result limit metadata");
    const int before=generations;
    auto wrong=windows;wrong[1].offset_samples++;
    expect(rejects([&]{session.generate(wrong,check);})&&generations==before,"gap/duplicate offsets rejected before CT2");
    expect(rejects([&]{session.generate({},check);})&&generations==before,"empty batch refused; no CT2 generation");
    auto nine=std::vector<FasterBatchWindow>();for(size_t i=0;i<9;++i)nine.push_back({i*161,pcm});
    expect(rejects([&]{session.generate(nine,check);})&&generations==before,"batch count nine refused, no implicit splitting");
    // Nonzero first offset valid for second batch; must be preserved exactly.
    wrong=windows;wrong[0].offset_samples=1000;wrong[1].offset_samples=1161;
    r=session.generate(wrong,check);
    expect(r[0].offset_samples==1000&&r[1].offset_samples==1161,"subsequent batches preserve global compacted offsets");
    missing_result=true;
    expect(rejects([&]{session.generate(windows,check);}),"malformed batch response rejected atomically");
    missing_result=false;invalid_score=true;
    expect(rejects([&]{session.generate(windows,check);}),"malformed result score rejected atomically");
    invalid_score=false;too_many_tokens=true;
    expect(rejects([&]{session.generate(windows,check);}),"out-of-contract generation extent rejected");
    too_many_tokens=false;generation_limit=true;
    r=session.generate(windows,check);
    expect(r[0].generation_limit_reached&&r[1].generation_limit_reached,"actual CT2 224 token cap flagged, not falsely complete");
    generation_limit=false;
    force_float=true;
    int decodes=generations;
    expect(rejects([&]{FasterDecodeSession rejected("verified-test-model",check);})&&decodes==generations,"reject silent FLOAT32 fallback");
    force_float=false;
    int fresh=generations;
    expect(rejects([&]{session.generate(windows,[]{throw std::runtime_error("cancelled");});})&&generations==fresh,
           "preflight cancellation stops before generation");
    expect(rejects([&]{session.generate(windows,[&]{if(generations>fresh)throw std::runtime_error("cancelled after CT2");});}),"post-native cancellation cannot return partial output");
    expect(session.try_close()&&session.try_close(),"close idempotent");
    expect(rejects([&]{session.generate(windows,check);}),"closed session refuses generation");
    return failures!=0;
}
