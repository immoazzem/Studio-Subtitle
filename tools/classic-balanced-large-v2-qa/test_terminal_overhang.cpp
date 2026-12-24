#include "classic_balanced_committed.h"
#include <fstream>
#include <iostream>
#include <iterator>
using namespace studio::classic;
int main(int argc,char**argv){
 if(argc!=2)return 2;
 int bad=0;auto expect=[&](bool b,const char*s){std::cout<<(b?"PASS ":"FAIL ")<<s<<"\n";bad+=!b;};
 auto reject=[](const std::vector<size_t>&ids,size_t frames){try{balanced_committed_window(ids,frames);return false;}catch(const std::invalid_argument&){return true;}};
 std::ifstream f(argv[1],std::ios::binary);std::vector<unsigned char>b{std::istreambuf_iterator<char>(f),{}};
 if(b.size()!=192)return 2;
 auto u=[&](size_t k){return unsigned(b.at(k))|(unsigned(b.at(k+1))<<8)|(unsigned(b.at(k+2))<<16)|(unsigned(b.at(k+3))<<24);};
 if(u(0)!=trial::wire_magic||u(8)!=43)return 2;std::vector<size_t>ids;for(size_t i=0;i<43;i++)ids.push_back(u(20+4*i));
 bool actual=false;try{auto p=balanced_committed_window(ids,1996);actual=p.text.size()==41&&p.pending.empty()&&p.terminal&&p.next_frame==1996;}catch(const std::invalid_argument&){}
 expect(actual,"actual terminal 2000 at real 1996 accepted without dropping text");
 bool cut=false;try{auto p=balanced_committed_window({50364,1,50414,50414,2,51364},1996);cut=p.text==std::vector<size_t>{1,2}&&p.terminal&&p.next_frame==1996;}catch(const std::invalid_argument&){}
 expect(cut,"last terminal cut can overhang by four frames");
 expect(reject({50364,1,51365},1996),"six-frame overhang rejected");
 expect(reject({50364,1,51364,51364,2},1996),"nonterminal overhang rejected");
 expect(reject({50364,1,51364,51364,2,51364},1996),"intermediate overhang rejected");
 expect(reject({50364,1,51364,51363,2,51364},1996),"reversed timestamps rejected");
 expect(reject({50364,51364},1996),"timestamp-only overhang rejected");
 expect(reject({50364,1,51364,51364},1996),"adjacent terminal timestamps are nonterminal");
 expect(reject({50364,1,51865},3000),"out-of-vocabulary timestamp rejected");
 return bad!=0;
}

