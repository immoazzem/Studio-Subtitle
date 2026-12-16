# Not added to the app build until the full audio -> timed cue path passes QA.
add_library(studio-classic-frontend STATIC classic_mel.cpp classic_tokenizer.cpp)
target_compile_features(studio-classic-frontend PUBLIC cxx_std_17)
target_include_directories(studio-classic-frontend PUBLIC "${CMAKE_CURRENT_SOURCE_DIR}")
set_target_properties(studio-classic-frontend PROPERTIES POSITION_INDEPENDENT_CODE ON CXX_VISIBILITY_PRESET hidden)
if(CMAKE_CXX_COMPILER_ID MATCHES "Clang|GNU")
  target_compile_options(studio-classic-frontend PRIVATE -ffp-contract=off)
endif()
