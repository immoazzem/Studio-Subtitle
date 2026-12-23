#include "android_smoke_contract.h"
#include <iostream>
#include <limits>
using namespace studio_qa;
int main() {
  std::vector<float> mel(feature_count, 0.f);
  if (!valid_features(mel)) return 1;
  mel.pop_back(); if (valid_features(mel)) return 2;
  mel.push_back(std::numeric_limits<float>::quiet_NaN()); if (valid_features(mel)) return 3;
  if (!valid_timestamps({0,450}) || valid_timestamps({10,0}) || valid_timestamps({0,451}) || valid_timestamps({0})) return 4;
  if (!valid_alignment<int64_t>({{0,0},{1,30},{2,450}}, {0.1f,0.9f}, 2)) return 5;
  if (valid_alignment<int64_t>({{0,0},{3,1}}, {0.1f,0.9f},2)) return 6;
  if (valid_alignment<int64_t>({{0,0},{1,451}}, {0.1f,0.9f},2)) return 7;
  if (valid_alignment<int64_t>({{1,1},{0,2}}, {0.1f,0.9f},2)) return 8;
  if (valid_alignment<int64_t>({{0,0},{1,1}}, {0.1f},2)) return 9;
  if (valid_alignment<int64_t>({{0,0},{1,1}}, {0.1f,std::numeric_limits<float>::quiet_NaN()},2)) return 10;
  if (valid_alignment<int64_t>({{0,0},{1,-1}}, {0.1f,0.9f},2)) return 11;
  if (valid_alignment<int64_t>({{0,40},{1,10}}, {0.1f,0.9f},2)) return 12;
  if (valid_alignment<int64_t>({{0,0},{2,30}}, {.1f,.9f},2)) return 13;
  if (valid_alignment<int64_t>({{1,0},{2,30}}, {.1f,.9f},2)) return 14;
  if (valid_alignment<int64_t>({{0,0},{1,30}}, {.1f,.9f},2)) return 15;
  auto w=map_word_groups<int64_t>({{0,0},{0,10},{1,10},{1,11},{2,20},{2,21},{3,30},{3,32},{4,45}}, {.2f,.6f,.8f,1.f},{2,1,1});
  if(w.size()!=3 || w[0].token_begin!=0 || w[0].token_end!=2 || w[0].start_ms!=0 || w[0].end_ms!=400 || std::abs(w[0].probability-.4)>1e-6 || w[1].token_begin!=2 || w[1].token_end!=3 || w[1].start_ms!=400 || w[1].end_ms!=600 || std::abs(w[1].probability-.8)>1e-6 || w[2].start_ms!=600 || w[2].end_ms!=900 || w[2].token_end!=4 || w[2].probability!=1) return 16;
  auto z=map_word_groups<int64_t>({{0,0},{1,0},{2,1}}, {.2f,.8f},{1,1});
  if(z.size()!=2 || z[0].start_ms!=0 || z[0].end_ms!=0 || z[1].end_ms!=20) return 17;
  auto reject=[](std::vector<size_t> g){ try { map_word_groups<int64_t>({{0,0},{1,1},{2,2}},{.2f,.8f},g); return false; } catch(const std::invalid_argument&) { return true; }};
  if(!reject({})||!reject({0,2})||!reject({1})||!reject({3})||!reject({1,std::numeric_limits<size_t>::max()})) return 18;
  try { map_word_groups<int64_t>({{0,0},{2,30}},{.2f,.8f},{1,1}); return 19; } catch(const std::invalid_argument&) {}
  return 0;
}
