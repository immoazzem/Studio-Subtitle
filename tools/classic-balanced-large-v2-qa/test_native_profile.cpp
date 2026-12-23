#include "classic_decode_session.h"
#include <iostream>
#include <vector>
#include <cmath>
using namespace studio::classic;
using namespace ctranslate2;
using namespace ctranslate2::models;
int main() {
    int failures=0;
    auto expect=[&](bool good,const char* name){std::cout<<(good?"PASS ":"FAIL ")<<name<<"\n"; failures+=!good;};
    const auto check=[]{};
    std::vector<float> mel(80*3000,0);
    TinyDecodeSession tiny("tiny",check);
    expect(requested==ComputeType::FLOAT32 && threads==1,"Tiny retains existing precision/thread count");
    WhisperOptions tinyOpt;
    tinyOpt.beam_size=1; tinyOpt.max_length=224;
    tiny.decode(mel,{50258,50266,50359},tinyOpt,check);
    expect(captured_options.beam_size==1&&captured_options.max_length==224,"Tiny keeps caller options");
    BalancedDecodeSession balanced("large-v2",check);
    expect(requested==ComputeType::INT8_FLOAT32&&threads==4,"Balanced requires INT8 and four threads");
    balanced.decode(mel,check);
    expect(captured_prompt==std::vector<size_t>{50258,50266,50359},"Japanese transcription timestamp prompt");
    auto& o=captured_options;
    expect(o.beam_size==2&&std::abs(o.patience-1.2f)<0.0001&&o.length_penalty==1&&o.repetition_penalty==1.5f&&o.no_repeat_ngram_size==3&&o.max_length==448,"Balanced options match pinned desktop first pass");
    expect(o.return_scores&&o.return_no_speech_prob&&o.suppress_blank&&o.max_initial_timestamp_index==50&&o.suppress_tokens==std::vector<int>{-1},"Balanced scores and pinned suppression");
    auto before=generations;
    force_float=true; bool rejected=false;
    try { BalancedDecodeSession fallback("large-v2",check); } catch(const std::exception&) {rejected=true;}
    expect(rejected&&generations==before,"effective FP32 fallback is rejected before decode");
    force_float=false;
    int checkpoints=0; before=constructions; rejected=false;
    try { BalancedDecodeSession cancelled("large-v2",[&]{++checkpoints;throw std::runtime_error("cancelled");}); } catch(const std::exception&) {rejected=true;}
    expect(rejected&&checkpoints==1&&constructions==before,"cancellation before model load");
    before=generations; rejected=false;
    try { balanced.decode(std::vector<float>(20,0),check); } catch(const std::exception&) {rejected=true;}
    expect(rejected&&generations==before,"malformed Mel rejected before generation");
    expect(balanced.try_close()&&balanced.try_close(),"close idempotent");
    rejected=false; try { balanced.decode(mel,check); } catch(const std::exception&) {rejected=true;}
    expect(rejected,"closed session rejects decode");
    return failures!=0;
}
