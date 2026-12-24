// QA only: evaluate four first-pass configurations on the very same encoded last
// repeated-speech window. No app option or preset is changed. The Python reporter
// requires baseline token IDs to match the full real JNI/CTA2 capture exactly.
#include "classic_balanced_window.h"
#include <ctranslate2/models/whisper.h>
#include <filesystem>
#include <fstream>
#include <iostream>
#include <stdexcept>

int main(int argc,char** argv) {
    if(argc!=3) return 2;
    const auto size=std::filesystem::file_size(argv[2]);
    if(size%sizeof(float)||size<1280||size>480000*sizeof(float)) return 2;
    std::vector<float> pcm(size/sizeof(float)); std::ifstream in(argv[2],std::ios::binary);
    if(!in.read(reinterpret_cast<char*>(pcm.data()),size))return 2;
    auto mel=studio::classic::balanced_window_mel(pcm,{});
    ctranslate2::ReplicaPoolConfig pool;pool.num_threads_per_replica=4;
    auto compute=ctranslate2::ComputeType::INT8_FLOAT32;
    ctranslate2::models::Whisper model(argv[1],ctranslate2::Device::CPU,compute,std::vector<int>{0},false,pool);
    if(model.get_first_replica().model()->effective_compute_type()!=compute) return 2;
    ctranslate2::StorageView features({1,80,3000},mel);
    const auto enc=model.encode(features,false).get();
    for(unsigned m=0;m<4;m++) {
        ctranslate2::models::WhisperOptions o;
        o.beam_size=2;o.patience=1.2f;o.length_penalty=1.0f;o.repetition_penalty=m&2?1.f:1.5f;
        o.no_repeat_ngram_size=m&1?0:3;o.max_length=448;o.return_scores=true;o.return_no_speech_prob=true;
        o.suppress_blank=true;o.max_initial_timestamp_index=50;o.suppress_tokens={-1};
        auto r=model.generate(enc,std::vector<std::vector<std::size_t>>{{50258,50266,50359}},o).at(0).get();
        if(r.sequences_ids.size()!=1) return 2;
        std::cout<<m;
        for(auto id:r.sequences_ids.front()) std::cout<<" "<<id;
        std::cout<<"\n";
    }
}
