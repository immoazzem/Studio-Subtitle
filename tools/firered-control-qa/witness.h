// Included only by the branch-gated staging script, never by a production target.
// Handoffs occur on the native caller AFTER actual layer computation and joined workers.
#pragma once
#include <cstdio>
#include <string>
#include <unistd.h>
static const char *const fireqa_root = "/data/data/com.studiosubtitle/cache/firered-control/";
static std::string fireqa_path(const char *key, int call) {
    return std::string(fireqa_root) + key + "-" + std::to_string(call);
}
static void fireqa_write(const char *key, int call, int value) {
    if (auto *f = std::fopen(fireqa_path(key, call).c_str(), "w")) {
        std::fprintf(f, "%d\n", value); std::fclose(f);
    }
}
static int fireqa_current() {
    int call = 0;
    if (auto *f = std::fopen(fireqa_path("latest",0).c_str(), "r")) {
        if (std::fscanf(f,"%d",&call) != 1) call = 0;
        std::fclose(f);
    }
    return call;
}
static int fireqa_begin(bool frames) {
    int call = fireqa_current() + 1;
    fireqa_write("latest",0,call);
    fireqa_write("mode",call,frames ? 1 : 0);
    return call;
}
static void fireqa_layer(int call, int layer) {
    fireqa_write(layer == 1 ? "initial" : "residual",call,layer);
    if (call != 1) return;
    const auto go = fireqa_path("release",layer);
    for (int i = 0; i < 9000 && ::access(go.c_str(),F_OK) != 0; ++i) usleep(10000);
}
static void fireqa_output(int call, const float *p, int frames) {
    if (auto *f = std::fopen(fireqa_path("probabilities",call).c_str(),"wb")) {
        std::fwrite(p,sizeof(float),frames,f); std::fclose(f);
    }
    fireqa_write("frames",call,frames);
}
