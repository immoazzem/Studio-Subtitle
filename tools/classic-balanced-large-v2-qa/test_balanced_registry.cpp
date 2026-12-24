#include "classic_balanced_session_registry.h"
#include "classic_decode_session.h"
#include <future>
#include <iostream>
#include <thread>
using namespace studio::classic;
using namespace ctranslate2::models;
int main(){
 int bad=0;
 auto expect=[&](bool b,const char* s){std::cout<<(b?"PASS ":"FAIL ")<<s<<"\n";bad+=!b;};
 auto reject=[](auto f){try{f();return false;}catch(const std::exception&){return true;}};
 BalancedSessionRegistry<BalancedDecodeSession> registry;
 auto make=[](){return std::make_unique<BalancedDecodeSession>("large-v2",[]{});};
 auto check=[]{};
 const std::vector<float> mel(240000,0);
 fake_generation.sequences_ids={{50364,10,11,50368}};
 auto before=constructions;
 auto id=registry.open(make,check);
 expect(id>0&&constructions==before+1,"open exactly one model");
 auto a=registry.decode(id,[&](auto& d){return d.decode_committed_aligned(mel,8,{});});
 auto b=registry.decode(id,[&](auto& d){return d.decode_committed_aligned(mel,8,{});});
 expect(a.committed&&b.committed&&constructions==before+1&&encodes==2,"two independent windows reuse model");
 expect(reject([&]{registry.open(make,check);})&&reject([&]{registry.oneShot(make);}),"active model rejects open and one-shot");
 expect(reject([&]{registry.decode(0,[](auto&){});})&&reject([&]{registry.close(id+1);}),"bad handles cannot touch session");
 expect(registry.decode(id,[&](auto&){return reject([&]{registry.close(id);})&&reject([&]{registry.decode(id,[](auto&){});})&&reject([&]{registry.open(make,check);});}),"reentrant busy calls reject");
 std::promise<void> entered,release;auto ready=entered.get_future();auto go=release.get_future();
 auto outstanding=std::async(std::launch::async,[&]{registry.decode(id,[&](auto&){entered.set_value();go.wait();});});
 ready.wait();
 expect(reject([&]{registry.close(id);})&&reject([&]{registry.decode(id,[](auto&){});})&&reject([&]{registry.oneShot(make);}),"concurrent busy calls reject");
 release.set_value();outstanding.get();
 expect(reject([&]{registry.decode(id,[](auto&){throw std::runtime_error("cancel");});}),"decode failure propagates");
 expect(registry.decode(id,[](auto&){return true;}),"decode failure does not leak gate");
 registry.close(id);
 expect(reject([&]{registry.decode(id,[](auto&){});})&&reject([&]{registry.close(id);}),"closed id stale");
 before=constructions;
 expect(reject([&]{registry.open([]()->std::unique_ptr<BalancedDecodeSession>{throw std::runtime_error("missing");},check);}),"failed construction rejects");
 int checks=0;
 expect(reject([&]{registry.open(make,[&]{if(++checks==2)throw std::runtime_error("cancel after load");});}),"cancelled open after load does not publish");
 auto id2=registry.open(make,check);
 expect(id2>id&&constructions==before+2,"failed open releases reservation and id never reused");
 expect(reject([&]{registry.close(id);})&&registry.decode(id2,[](auto&){return true;}),"stale id cannot close newer model");
 registry.close(id2);
 expect(registry.oneShot([]{return true;}),"one-shot resumes after persistent close");
 expect(reject([&]{registry.oneShot([&]{registry.open(make,check);return false;});}),"one-shot blocks persistent reentrant open");
 return bad!=0;
}
