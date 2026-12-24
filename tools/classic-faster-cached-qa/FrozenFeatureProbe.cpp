// Diagnostic only: include the *exact reviewed* native settings in the same translation unit.
// Never link this executable into the Android APK.
#include "classic_faster_batch.cpp"
#include <fstream>
#include <iostream>
#include <iomanip>
#include <limits>

static std::vector<float> read_f32(const char* path,std::size_t max_count){
    std::ifstream in(path,std::ios::binary|std::ios::ate);
    const auto len=in.tellg();
    if(len<=0||len%4||static_cast<std::size_t>(len)/4>max_count)throw std::invalid_argument("invalid Float32 file");
    std::vector<float> f(static_cast<std::size_t>(len)/4);
    in.seekg(0);
    if(!in.read(reinterpret_cast<char*>(f.data()),len))throw std::runtime_error("reading Float32 failed");
    return f;
}
int main(int n,char** argv){
    if(n!=4)throw std::invalid_argument("dump PCM FEATURES, or generate VERIFIED_MODEL FROZEN_FEATURES");
    if(std::string(argv[1])=="dump"){
        auto pcm=read_f32(argv[2],480000);
        auto f=studio::classic::faster_input_mel(pcm);
        std::ofstream out(argv[3],std::ios::binary);
        if(!out.write(reinterpret_cast<const char*>(f.data()),f.size()*4))throw std::runtime_error("MEL write failed");
        return 0;
    }
    if(std::string(argv[1])!="generate")throw std::invalid_argument("bad probe mode");
    auto features=read_f32(argv[3],2*80*3000);
    if(features.size()!=2*80*3000)throw std::invalid_argument("need exactly the frozen two-window tensor");
    ctranslate2::ReplicaPoolConfig pool;
    pool.num_threads_per_replica=4;
    const auto precision=ctranslate2::ComputeType::INT8_FLOAT32;
    ctranslate2::models::Whisper engine(argv[2],ctranslate2::Device::CPU,precision,std::vector<int>{0},false,pool);
    if(engine.get_first_replica().model()->effective_compute_type()!=precision)throw std::runtime_error("wrong precision");
    ctranslate2::StorageView view({2,80,3000},features);
    auto encoded=engine.encode(view,false).get();
    auto results=engine.generate(encoded,std::vector<std::vector<std::size_t>>(2,{50258,50266,50359}),
                                 studio::classic::faster_options());
    if(results.size()!=2)throw std::runtime_error("wrong batch result count");
    std::cout<<std::setprecision(std::numeric_limits<float>::max_digits10);
    for(auto& f:results){
        auto r=f.get();
        const auto& seq=r.sequences_ids.at(0);
        std::cout<<"{\"score\":"<<r.scores.at(0)<<",\"no_speech_prob\":"<<r.no_speech_prob<<",\"tokens\":[";
        for(size_t i=0;i<seq.size();++i){if(i)std::cout<<',';std::cout<<seq[i];}
        std::cout<<"]}\n";
    }
}
