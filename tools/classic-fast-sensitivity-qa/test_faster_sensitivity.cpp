#include "classic_faster_batch.h"
#include <ctranslate2/models/whisper.h>
#include <iostream>
#include <stdexcept>
using namespace studio::classic;
using namespace ctranslate2;
using namespace ctranslate2::models;

int main(){
    int failures=0;
    auto expect=[&](bool ok,const char* msg){std::cout<<(ok?"PASS ":"FAIL ")<<msg<<"\n";failures+=!ok;};
    auto rejects=[](auto f){try{f();return false;}catch(const std::exception&){return true;}};
    const std::vector<FasterBatchWindow> windows{{0,std::vector<float>(3200,.1f)},{3200,std::vector<float>(8000,.2f)}};
    const std::vector<std::vector<size_t>> prompt(2,{50258,50266,50359});
    auto unchanged=[](const WhisperOptions& a,const WhisperOptions& b){
        return a.length_penalty==b.length_penalty&&a.repetition_penalty==b.repetition_penalty&&
        a.no_repeat_ngram_size==b.no_repeat_ngram_size&&a.max_length==b.max_length&&
        a.sampling_temperature==b.sampling_temperature&&a.max_initial_timestamp_index==b.max_initial_timestamp_index&&
        a.return_scores==b.return_scores&&a.return_no_speech_prob==b.return_no_speech_prob;
    };
    FasterDecodeSession legacy("test-only-model");
    legacy.generate(windows);
    const auto baseline=captured_options;
    expect(baseline.beam_size==2&&baseline.patience==2.f&&baseline.suppress_blank&&baseline.suppress_tokens.size()==88&&
           captured_prompts==prompt&&baseline.sampling_temperature==0.f,"existing balanced default route unchanged");
    expect(legacy.try_close(),"legacy session closed");
    auto exercise=[&](FasterSensitivity sensitivity,size_t beam,float patience,bool blank,bool empty){
        const auto before=generations;
        FasterDecodeSession session("test-only-model",sensitivity);
        const auto rows=session.generate_aligned(windows);
        const auto opts=captured_options;
        expect(rows.size()==2&&encodes==generations&&generations==before+1&&captured_shape==std::vector<int>{2,80,3000}&&generate_encoded,
               "exact single batched transport, same activation");
        expect(opts.beam_size==beam&&opts.patience==patience&&opts.suppress_blank==blank,
               sensitivity==FasterSensitivity::Aggressive?"aggressive explicit effective decode settings":
               sensitivity==FasterSensitivity::Conservative?"conservative explicit effective decode settings":"explicit balanced settings match legacy");
        expect(empty?opts.suppress_tokens.empty():opts.suppress_tokens==baseline.suppress_tokens,
               empty?"aggressive empty suppression forwarded; no special-token fallback":"default suppression exactly same as pinned balanced");
        expect(unchanged(opts,baseline),"temperature/penalties/max-length/timestamp-default/metadata unchanged");
        expect(captured_prompts==prompt&&captured_align_prompt==prompt[0],"independent same Japanese timestamp prompt for each window and DTW");
        session.generate(windows);
        expect(captured_prompts==prompt,"second batch never conditions on previous tokens even aggressive profile");
        expect(session.try_close(),"profile session closed");
    };
    exercise(FasterSensitivity::Conservative,1,1.5f,true,false);
    exercise(FasterSensitivity::Aggressive,5,2.5f,false,true);
    exercise(FasterSensitivity::Balanced,2,2.f,true,false);
    // Invalid profile must fail before a model load or any CT2 operation.
    threads=0;const auto before=generations;
    expect(rejects([&]{FasterDecodeSession invalid("test-only-model",static_cast<FasterSensitivity>(99));})&&threads==0&&generations==before,
           "unknown sensitivity rejected before model creation");

    expect(faster_sensitivity_from_wire(0)==FasterSensitivity::Balanced&&
           faster_sensitivity_from_wire(1)==FasterSensitivity::Conservative&&
           faster_sensitivity_from_wire(2)==FasterSensitivity::Aggressive,"explicit JNI integer mapping");
    expect(rejects([&]{faster_sensitivity_from_wire(-1);})&&rejects([&]{faster_sensitivity_from_wire(3);})&&
           rejects([&]{faster_sensitivity_from_wire(99);}),"unknown JNI code fails closed, no balanced default");
    return failures!=0;
}
