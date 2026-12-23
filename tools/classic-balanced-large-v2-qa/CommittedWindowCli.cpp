#include "classic_balanced_committed.h"
#include <iostream>
#include <sstream>
#include <string>
using namespace studio::classic;
int main(){
 std::string line;
 while(std::getline(std::cin,line)){
  std::istringstream in(line);
  size_t frames,n;
  if(!(in>>frames>>n)||n>448)return 2;
  std::vector<size_t> ids(n);
  for(auto &id:ids)if(!(in>>id))return 2;
  std::string extra;if(in>>extra)return 2;
  try{
   const auto r=balanced_committed_window(ids,frames);
   std::cout<<r.next_frame<<" "<<r.terminal<<" "<<r.text.size();
   for(auto id:r.text)std::cout<<" "<<id;
   std::cout<<" "<<r.pending.size();
   for(auto id:r.pending)std::cout<<" "<<id;
   std::cout<<"\n";
  }catch(const std::invalid_argument&){std::cout<<"REJECT\n";}
 }
}
