#include "classic_decode_session.h"
#include <iostream>
using namespace studio::classic;
using namespace ctranslate2::models;
int main(){
    int failed=0;
    auto expect=[&](bool b,const char*n){std::cout<<(b?"PASS ":"FAIL ")<<n<<"\n";failed+=!b;};
    auto reject=[&](auto f){try{f();return false;}catch(const std::exception&){return true;}};
    BalancedDecodeSession session("large-v2",[]{});
    std::vector<float> mel(240000,0);
    auto out=session.decode_aligned(mel,8,{});
    expect(encodes==1&&generations==1&&alignments==1&&generate_encoded&&align_encoded,"encode once reused for genuine generation and alignment");
    expect(aligned_prompt==std::vector<size_t>{50258,50266,50359}&&aligned_text==std::vector<size_t>{10,11}&&aligned_frames==std::vector<size_t>{8}&&aligned_width==7,"original Japanese prompt, genuine text IDs, unpadded frames, median 7");
    expect(out.alignment.has_value()&&out.generated.sequences_ids==fake_generation.sequences_ids,"preserve raw CT2 generation and valid alignment");
    fake_generation.sequences_ids={{50364,50370}};
    expect(!session.decode_aligned(mel,8,{}).alignment&&alignments==1,"empty text not aligned");
    fake_generation.sequences_ids={std::vector<size_t>(444,10)};
    expect(!session.decode_aligned(mel,8,{}).alignment&&alignments==1,"capped generation not aligned");
    fake_generation.sequences_ids={{50364,10,11,50370}};
    expect(!session.decode_aligned(mel,1,{}).alignment&&alignments==1,"sub-stride window not aligned");
    fake_alignment.alignments={{0,0},{2,3}};
    expect(reject([&]{session.decode_aligned(mel,8,{});}),"reject invalid actual returned path");
    auto before=encodes;
    expect(reject([&]{session.decode_aligned(mel,3001,{});})&&encodes==before,"reject impossible frame bound before encode");
    before=encodes;
    expect(reject([&]{session.decode_aligned(mel,8,[]{throw std::runtime_error("cancel");});})&&encodes==before,"cancellation before encoder");
    return failed!=0;
}
