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
  return 0;
}
