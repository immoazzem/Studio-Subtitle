#include "classic_balanced_committed_packet.h"
#include <fstream>
#include <iostream>
#include <iterator>
using namespace studio::classic;
using Path=std::vector<std::pair<int,int>>;
using Ids=std::vector<size_t>;
static Path path(size_t n,size_t frames){
 Path out;
 for(size_t r=0;r<=n;r++)out.emplace_back(r,0);
 for(size_t c=1;c<frames/2;c++)out.emplace_back(n,c);
 return out;
}
static void write_file(const char* name,const std::vector<uint8_t>& b){
 std::ofstream f(name,std::ios::binary);f.write(reinterpret_cast<const char*>(b.data()),b.size());
 if(!f)throw std::runtime_error("output failed");
}
int main(int argc,char** argv){
 if(argc!=2)return 2;
 int fail=0;auto expect=[&](bool ok,const char* s){std::cout<<(ok?"PASS ":"FAIL ")<<s<<"\n";fail+=!ok;};
 auto reject=[](auto f){try{f();return false;}catch(const std::invalid_argument&){return true;}};
 const Ids partial={50364,11,50414,50414,22};
 const auto p=balanced_committed_window(partial,201);
 const auto prefix=path(1,201);
 const auto b=encode_balanced_committed_packet(partial,-.1f,.2f,201,p,prefix,{.8f});
 expect(b.size()==32+20+4*partial.size()+4+8*prefix.size()&&b[3]=='2',"prefix packet uses separate CTA2 format");
 write_file("partial.cta2",b);
 auto forged=p;forged.next_frame=201;
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,forged,prefix,{.8f});}),"forged tentative seek rejected");
 forged=p;forged.text.push_back(22);
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,forged,prefix,{.8f});}),"forged accepted IDs rejected");
 forged=p;forged.pending.clear();
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,forged,prefix,{.8f});}),"forged pending IDs rejected");
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,std::nullopt,prefix,{.8f});}),"missing present plan rejected");
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,p,path(2,201),{.8f,.9f});}),"full-token path rejected on prefix");
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,p,path(1,100),{.8f});}),"path truncated at tentative seek rejected");
 expect(reject([&]{encode_balanced_committed_packet(partial,-.1f,.2f,201,p,prefix,{1.1f});}),"bad probability rejected");
 const Ids noAccepted={50365,50366,11};
 write_file("pending-only.cta2",encode_balanced_committed_packet(noAccepted,-.1f,.2f,8,balanced_committed_window(noAccepted,8),Path{},{}));
 write_file("empty.cta2",encode_balanced_committed_packet({},-.1f,.2f,8,balanced_committed_window({},8),Path{},{}));
 write_file("capped.cta2",encode_balanced_committed_packet(Ids(444,11),-.1f,.2f,201,std::nullopt,Path{},{}));
 write_file("substride.cta2",encode_balanced_committed_packet({11},-.1f,.2f,1,std::nullopt,Path{},{}));
 expect(reject([&]{encode_balanced_committed_packet(Ids(444,11),-.1f,.2f,201,p,Path{},{});}),"capped present plan rejected");
 expect(reject([&]{encode_balanced_committed_packet({11},-.1f,.2f,1,std::nullopt,prefix,{.8f});}),"sub-stride fake alignment rejected");
 std::ifstream f(argv[1],std::ios::binary);std::vector<uint8_t> raw{std::istreambuf_iterator<char>(f),{}};
 if(raw.size()!=4356)return 2;
 auto u=[&](size_t off){return unsigned(raw.at(off))|(unsigned(raw.at(off+1))<<8)|(unsigned(raw.at(off+2))<<16)|(unsigned(raw.at(off+3))<<24);};
 auto fl=[&](size_t off){auto x=u(off);float v;std::memcpy(&v,&x,4);return v;};
 if(u(0)!=0x31415443 || u(16)!=trial::wire_magic || u(8)!=44 || u(12)!=494)return 2;
 Ids ids;for(size_t i=0;i<u(24);i++)ids.push_back(u(36+4*i));
 const size_t base=16+u(4);std::vector<float> probs;
 for(size_t i=0;i<u(8);i++)probs.push_back(fl(base+4*i));
 Path actual;size_t at=base+4*u(8);
 while(at<raw.size()){actual.emplace_back(u(at),u(at+4));at+=8;}
 auto actualPlan=balanced_committed_window(ids,900);
 expect(actualPlan.terminal&&actualPlan.text.size()==44&&actualPlan.pending.empty(),"real terminal capture has 44 committed text IDs");
 write_file("actual-terminal.cta2",encode_balanced_committed_packet(ids,fl(28),fl(32),900,actualPlan,actual,probs));
 return fail!=0;
}
