#include "classic_decode_session.h"
#include <fstream>
#include <iostream>
#include <iterator>
using namespace studio::classic;
using namespace ctranslate2::models;

int main(int argc,char**argv){
 int fail=0; auto expect=[&](bool ok,const char*name){std::cout<<(ok?"PASS ":"FAIL ")<<name<<"\n";fail+=!ok;};
 auto reject=[](auto f){try{f();return false;}catch(const std::exception&){return true;}};
 const std::vector<float> mel(240000,0);
 BalancedDecodeSession s("large-v2",{});
 auto run=[&](size_t frames){
#ifdef BASELINE_RED
  return s.decode_aligned(mel,frames,{});
#else
  return s.decode_committed_aligned(mel,frames,{});
#endif
 };
 auto fake_path=[](size_t n,size_t frames){
  fake_alignment.alignments.clear(); fake_alignment.text_token_probs.assign(n,.5f);
  for(size_t row=0;row<=n;row++) fake_alignment.alignments.emplace_back(row,0);
  for(size_t col=1;col<frames/2;col++)fake_alignment.alignments.emplace_back(n,col);
 };
 auto check_case=[&](const std::vector<size_t>& ids,size_t frames,const std::vector<size_t>& wanted,
                      size_t next,bool terminal,const std::vector<size_t>& pending,const char* label){
  fake_generation.sequences_ids={ids};fake_path(wanted.size(),frames);
  auto e=encodes,g=generations,a=alignments;
  bool good=false;
  try{
   auto r=run(frames);
   good=encodes==e+1&&generations==g+1&&alignments==a+1&&generate_encoded&&align_encoded&&
    aligned_text==wanted&&aligned_frames==std::vector<size_t>{frames}&&aligned_width==7&&
    r.generated.sequences_ids.front()==ids&&r.alignment.has_value();
#ifndef BASELINE_RED
   good=good&&r.committed.has_value()&&r.committed->text==wanted&&r.committed->pending==pending&&
    r.committed->next_frame==next&&r.committed->terminal==terminal;
#endif
  }catch(const std::exception& ex){std::cout<<"CONTROL "<<ex.what()<<"\n";}
  expect(good,label);
 };
 check_case({50364,11,50414,50414,22},200,{11},100,false,{22},"partial tail aligns accepted prefix across full 200 frames");
 check_case({50364,11,50414,50414,22,50464},200,{11,22},200,true,{},"terminal cuts keep all committed IDs and full seek");
 check_case({50364,11,22},200,{11,22},200,false,{},"no cuts nonterminal aligns all text but exposes terminal=false");
 check_case({50364,11,50414},200,{11},200,true,{},"single terminal ignores unfinished policy");
 if(argc!=2)return 2;
 std::ifstream f(argv[1],std::ios::binary);
 std::vector<unsigned char> b{std::istreambuf_iterator<char>(f),{}};
 if(b.size()!=4356)return 2;
 auto u=[&](size_t off){return unsigned(b.at(off))|(unsigned(b.at(off+1))<<8)|(unsigned(b.at(off+2))<<16)|(unsigned(b.at(off+3))<<24);};
 if(u(0)!=0x31415443||u(16)!=0x314c5443||u(24)!=48)return 2;
 std::vector<size_t> ids;
 for(size_t i=0;i<48;i++)ids.push_back(u(36+4*i));
 auto full=balanced_text_tokens(ids);
 if(full.size()!=44)return 2;
 check_case(ids,900,full,900,true,{},"stored genuine token sequence aligns 44 text IDs (stub only)");
 ids.pop_back();
 check_case(ids,900,{full.begin(),full.begin()+25},500,false,{full.begin()+25,full.end()},"synthetic trimmed-terminal control aligns 25, retains 19 (stub only)");
 fake_generation.sequences_ids={{}};auto a=alignments;
 expect(!run(8).alignment&&alignments==a,"no text skips alignment");
 fake_generation.sequences_ids={std::vector<size_t>(444,10)};a=alignments;
 expect(!run(900).alignment&&alignments==a,"capped skips alignment");
 for(auto invalid:std::vector<std::vector<size_t>>{{50364,11,50364,50364,22},{50364,11,50464,50414,22},{11,50414,50414,22},{50364,11,50414,50414,50266},{50364,11,50564}}){
  fake_generation.sequences_ids={invalid};fake_path(balanced_text_tokens(invalid).size(),200);a=alignments;
  expect(reject([&]{run(200);})&&alignments==a,"malformed timestamp/control rejects before alignment");
 }
 fake_generation.sequences_ids={{50364,11,50414,50414,22}};fake_path(2,200);
 expect(reject([&]{run(200);}),"reject stale full-token DTW returned for committed-prefix alignment");
 return fail!=0;
}
