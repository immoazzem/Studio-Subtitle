// QA replacement for the upstream C recognition API only. No weights or inference.
#include "tinyasr.h"
#include <filesystem>
#include <string>
#include <stdexcept>
#include <vector>
struct tinyasr_models { std::string mode; uint32_t threads=0; };
struct tinyasr_file { std::string mode; int pushes=0; bool finished=false; std::vector<const char*> queue; };
static void must(bool pass){if(!pass) throw std::runtime_error("Unexpected scripted C API input");}
uint32_t tinyasr_version(){return 10;}
tinyasr_models* tinyasr_load_file(const char* asr,const char* vad,char*,size_t){
    namespace fs=std::filesystem;
    fs::path a(asr), v(vad); must(a.parent_path()==v.parent_path());
    must(a.filename()=="ja.tzf" && fs::file_size(a)==786557 && v.filename()=="silero_vad.onnx" && fs::file_size(v)==656003);
    std::string dir=a.parent_path().parent_path().filename().string();
    auto suffix=std::string(u8"-確認𠮷");
    must(dir.size()>suffix.size() && dir.compare(dir.size()-suffix.size(),suffix.size(),suffix)==0);
    return new tinyasr_models{dir.substr(0,dir.size()-suffix.size()),0};
}
void tinyasr_free(tinyasr_models* m){delete m;}
void tinyasr_set_threads(tinyasr_models* m,uint32_t t){must(t>=1 && t<=4);m->threads=t;}
tinyasr_file* tinyasr_file_new(const tinyasr_models* m,const char* lang,uint32_t beam,char*,size_t){
    must(m->threads>0 && std::string(lang)=="ja" && beam==4);
    return new tinyasr_file{m->mode,0,false,{}};
}
void tinyasr_file_free(tinyasr_file* f){delete f;}
void tinyasr_file_push(tinyasr_file* f,const float* pcm,size_t n){
    must(!f->finished && f->queue.empty() && f->pushes<2);
    must(n==(f->pushes==0?32000u:17u));
    for(size_t i=0;i<n;i++) must(pcm[i]==((i+32000u*f->pushes)%2==0?0.25f:-0.5f));
    if(++f->pushes==1){
        f->queue.push_back("[]");
        f->queue.push_back(u8R"([{"text":"朝","start":0.12,"end":0.36},{"text":"です。","start":0.36,"end":0.73,"join":true}])");
    } else f->queue.push_back(u8R"([{"text":"𠮷","start":0.88,"end":0.99},{"text":"<&>","start":0.99,"end":1.12}])");
}
void tinyasr_file_finish(tinyasr_file* f){
    must(!f->finished && f->pushes==2 && f->queue.empty()); f->finished=true;
    if(f->mode=="ok") f->queue.push_back(u8R"([{"text":"終わり。","start":1.222,"end":2.04}])");
    else if(f->mode=="overlap") f->queue.push_back(u8R"([{"text":"順序","start":1.11,"end":1.5}])");
    else if(f->mode=="badjoin") f->queue.push_back(u8R"([{"text":"誤り","start":1.22,"end":1.5,"join":"true"}])");
    else must(false);
}
const char* tinyasr_file_next(tinyasr_file* f){
    if(f->queue.empty()) return nullptr;
    auto p=f->queue.front(); f->queue.erase(f->queue.begin()); return p;
}
