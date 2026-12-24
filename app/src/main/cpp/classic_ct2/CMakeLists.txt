cmake_minimum_required(VERSION 3.22.1)
project(studio_classic_ct2 LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
  message(FATAL_ERROR "Studio Classic CT2 app library is built only for Android arm64-v8a.")
endif()
add_subdirectory("${CT2_SOURCE_DIR}" ct2 EXCLUDE_FROM_ALL)
add_library(studiosubtitle_classic_ct2 SHARED classic_mel.cpp classic_tokenizer.cpp classic_jni.cpp classic_long_jni.cpp classic_balanced_jni.cpp classic_faster_batch.cpp classic_faster_features.cpp classic_faster_alignment.cpp classic_faster_jni.cpp)
target_link_libraries(studiosubtitle_classic_ct2 PRIVATE ctranslate2)
target_compile_options(studiosubtitle_classic_ct2 PRIVATE -fvisibility=hidden -ffp-contract=off)
target_link_options(studiosubtitle_classic_ct2 PRIVATE "-Wl,--exclude-libs,ALL"
  "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map" "-Wl,-z,max-page-size=16384" "-Wl,--no-undefined")

