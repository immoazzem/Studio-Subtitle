#include "classic_decode_session.h"
#include <iostream>
#include <filesystem>
int main(){
    if (std::filesystem::exists("./missing-test-checkpoint")) return 2;
    bool tiny=false,balanced=false;
    try { studio::classic::TinyDecodeSession s("./missing-test-checkpoint",{}); } catch(const std::exception& e){ tiny=true; std::cout<<"Tiny missing model rejected: "<<e.what()<<"\n"; }
    try { studio::classic::BalancedDecodeSession s("./missing-test-checkpoint",{}); } catch(const std::exception& e){ balanced=true; std::cout<<"Balanced missing model rejected: "<<e.what()<<"\n"; }
    return !(tiny&&balanced);
}
