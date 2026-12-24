#include "classic_faster_batch.h"
#include <fstream>
#include <iostream>
#include <vector>
#include <stdexcept>

int main(int n,char** arguments){
    if(n!=3)throw std::invalid_argument("input and output paths required");
    std::ifstream in(arguments[1],std::ios::binary|std::ios::ate);
    auto len=in.tellg();
    if(len<=0||len>480000*4||len%4!=0)throw std::invalid_argument("invalid PCM bytes");
    std::vector<float> pcm(static_cast<size_t>(len)/4);
    in.seekg(0);
    if(!in.read(reinterpret_cast<char*>(pcm.data()),len))throw std::runtime_error("PCM read failed");
    const auto data=studio::classic::faster_input_mel(pcm);
    std::ofstream out(arguments[2],std::ios::binary);
    if(!out.write(reinterpret_cast<const char*>(data.data()),data.size()*4))throw std::runtime_error("feature write failed");
}
