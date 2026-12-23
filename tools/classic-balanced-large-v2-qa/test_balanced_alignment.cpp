#include "classic_balanced_alignment.h"
#include <iostream>
#include <limits>
#include <fstream>
using namespace studio::classic;
int main(int argc,char** argv){
    int fail=0;
    auto expect=[&](bool b,const char*n){std::cout<<(b?"PASS ":"FAIL ")<<n<<"\n";fail+=!b;};
    using Path=std::vector<std::pair<int,int>>;
    auto valid=[](Path p,std::vector<float> probs,size_t n,size_t frames){try{require_balanced_alignment(p,probs,n,frames);return true;}catch(const std::exception&){return false;}};
    Path p={{0,0},{0,1},{1,1},{2,2},{2,3}};
    expect(valid(p,{.5f,.9f},2,8),"complete 2-token path + EOT and unpadded frame extent");
    expect(!valid(p,{.5f},2,8),"missing probability");
    expect(!valid(p,{.5f,1.1f},2,8),"invalid probability");
    expect(!valid(p,{.5f,std::numeric_limits<float>::quiet_NaN()},2,8),"nonfinite probability");
    expect(!valid({{0,0},{2,1},{2,2},{2,3}},{.5f,.9f},2,8),"skipped token row");
    expect(!valid({{0,0},{0,0},{1,1},{2,2},{2,3}},{.5f,.9f},2,8),"duplicate path coordinate");
    expect(!valid({{0,0},{1,2},{2,3}},{.5f,.9f},2,8),"skipped acoustic frame");
    expect(!valid({{0,0},{1,1},{2,2}},{.5f,.9f},2,8),"missing final acoustic frame");
    expect(!valid({{0,0},{1,1},{1,2},{1,3}},{.5f,.9f},2,8),"missing EOT alignment row");
    expect(!valid({{-1,0},{0,1},{1,2},{2,3}},{.5f,.9f},2,8),"negative index");
    expect(!valid(p,{.5f,.9f},2,6),"padded time rejected");
    expect(!valid(p,{.5f,.9f},2,3001),"invalid frame extent");
    expect(!valid({}, {},0,8),"no invented empty alignment");
    const auto ctl=trial::encode({50364,10,11,50370},-.1f,.2f,0);
    const auto packet=encode_balanced_aligned_packet(ctl,p,{.5f,.9f},2,8,false);
    expect(packet.size()==16+ctl.size()+8+8*p.size()&&packet[0]=='C'&&packet[1]=='T'&&packet[2]=='A'&&packet[3]=='1',"combined native CTA1 length and magic");
    bool rejected=false;try{encode_balanced_aligned_packet(ctl,p,{.5f,.9f},2,8,true);}catch(const std::exception&){rejected=true;}
    expect(rejected,"packet forbids fabricated alignment for capped generation");
    if(argc==2){std::ofstream out(argv[1],std::ios::binary);out.write(reinterpret_cast<const char*>(packet.data()),packet.size());if(!out)return 2;}
    return fail!=0;
}
