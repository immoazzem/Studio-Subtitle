// CI-only observer. No product control callback and no synthetic result.
// Wait only if a UI test arms this particular completed native boundary.
#include <cstdio>
#include <cstdlib>
#include <string>
#include <unistd.h>
namespace hyqa {
inline std::string base() { return "/data/data/com.studiosubtitle/cache/hymt-load-control/"; }
inline int attempt() {
    FILE *f = std::fopen((base()+"attempt").c_str(),"r");
    int id = 0;
    if (f) { if (std::fscanf(f,"%d",&id)!=1) id=0; std::fclose(f); }
    return id;
}
inline void mark(const char *what, unsigned long long n) {
    const int id=attempt(); if(id<1 || id>2) return;
    const std::string key=std::string(what)+"-"+std::to_string(id);
    const std::string file=base()+key;
    FILE *f=std::fopen((file+".tmp").c_str(),"w"); if(!f) std::abort();
    std::fprintf(f,"%llu",n); std::fclose(f);
    if(std::rename((file+".tmp").c_str(),file.c_str())!=0) std::abort();
    if(::access((base()+"arm-"+key).c_str(),F_OK)==0) {
        for(int i=0;i<9000;++i) {
            if(::access((base()+"release-"+key).c_str(),F_OK)==0) return;
            ::usleep(10000);
        }
        std::abort(); // missed hand-off is a red test, not a product outcome
    }
}
inline void tensor(size_t done, size_t size) {
    // size_done is cumulative over all backend buffers in this real model load.
    // Per-worker count resets on the first transfer, including fresh reuse of the same worker.
    static thread_local unsigned which=0;
    if(done==size) which=0;
    if(++which<=3) { const auto name="tensor"+std::to_string(which); mark(name.c_str(),done); }
}
}
