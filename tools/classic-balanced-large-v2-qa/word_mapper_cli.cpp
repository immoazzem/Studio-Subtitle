#include "android_smoke_contract.h"
#include <iomanip>
#include <iostream>
#include <limits>
#include <string>
int main(){
 try{
  size_t n=0,m=0,g=0;
  if(!(std::cin>>n>>m>>g)||n==0||n>448||m==0||m>4096||g==0||g>n) throw std::runtime_error("counts");
  std::vector<std::pair<int64_t,int64_t>> pairs(m); std::vector<float> probs(n); std::vector<size_t> lengths(g);
  for(auto& [t,f]:pairs) if(!(std::cin>>t>>f)) throw std::runtime_error("pair");
  for(auto& p:probs) if(!(std::cin>>p)) throw std::runtime_error("prob");
  for(auto& l:lengths) if(!(std::cin>>l)) throw std::runtime_error("length");
  std::string trailing; if(std::cin>>trailing) throw std::runtime_error("trailing data");
  auto words=studio_qa::map_word_groups(pairs,probs,lengths);
  std::cout<<std::setprecision(std::numeric_limits<double>::max_digits10);
  for(auto& w:words) std::cout<<w.token_begin<<' '<<w.token_end<<' '<<w.start_ms<<' '<<w.end_ms<<' '<<w.probability<<'\n';
  return 0;
 }catch(const std::exception& e){std::cerr<<e.what()<<'\n';return 1;}
}
