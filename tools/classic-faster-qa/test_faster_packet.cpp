#include "classic_faster_packet.h"
#include <cassert>
#include <fstream>
#include <functional>
#include <iostream>
#include <stdexcept>
using namespace studio::classic;
FasterAlignedWindow row(uint64_t off,size_t samples,std::vector<size_t> ids){
    float score=-.5f;
    FasterRawWindow raw{off,samples,ids,score,float(double(score)*ids.size()/(ids.size()+1.0)),.1f,false};
    auto plan=plan_faster_alignment(raw);
    std::vector<float> probs(plan.text.size(),.75f);
    std::vector<std::pair<size_t,size_t>> path;
    if(!plan.text.empty()){
        for(size_t r=0;r<=plan.text.size();r++)path.emplace_back(r,0);
        for(size_t c=1;c<plan.frames/2;c++)path.emplace_back(plan.text.size(),c);
    }
    return {raw,plan,path,probs};
}
int main(int argc,char**argv){
    auto a=row(0,320,{50364,10,50365});
    auto b=row(320,16000,{50364,20,50365,50365,21});
    auto c=row(16320,512,{});
    auto bytes=encode_faster_packet({a,b,c});
    assert(bytes.size()>24 && bytes.size()<faster_packet_max_bytes);
    assert(bytes[0]=='F'&&bytes[1]=='S'&&bytes[2]=='T'&&bytes[3]=='1');
    int failures=0;
    auto reject=[&](auto mutate){
        auto x=a,y=b,z=c;
        try{mutate(x,y,z);encode_faster_packet({x,y,z});}
        catch(const std::invalid_argument&){failures++;return;}
        throw std::logic_error("accepted malformed Faster packet source");
    };
    reject([](auto&x,auto&,auto&){x.raw.offset_samples=1;});
    reject([](auto&,auto&y,auto&){y.raw.offset_samples++;});
    reject([](auto&x,auto&,auto&){x.raw.sample_count=0;});
    reject([](auto&x,auto&,auto&){x.raw.generation_limit_reached=true;});
    reject([](auto&x,auto&,auto&){x.raw.avg_logprob=.9f;});
    reject([](auto&x,auto&,auto&){x.raw.no_speech_prob=2.f;});
    reject([](auto&x,auto&,auto&){x.plan.frames=200;});
    reject([](auto&x,auto&,auto&){x.plan.segments[0].start=.5;});
    reject([](auto&x,auto&,auto&){x.plan.text.push_back(11);});
    reject([](auto&,auto&y,auto&){y.plan.deferred_text.clear();});
    reject([](auto&x,auto&,auto&){x.path.back().second--;});
    reject([](auto&x,auto&,auto&){x.path[1]=x.path[0];});
    reject([](auto&x,auto&,auto&){x.probabilities[0]=1.1f;});
    reject([](auto&,auto&,auto&z){z.path={{1,0}};});
    assert(failures==14);
    if(argc==2){std::ofstream f(argv[1],std::ios::binary);f.write(reinterpret_cast<const char*>(bytes.data()),bytes.size());assert(f);}
    std::cout<<"Exact bounded Faster FST1 C++ packet: 3 windows (incl deferred and EOT-only), 14 negative controls; "<<bytes.size()<<" bytes\n";
}
