cmake_minimum_required(VERSION 3.22.1)
project(studio_classic_ct2 LANGUAGES CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")
  message(FATAL_ERROR "Studio Classic CT2 app library is built only for Android arm64-v8a.")
endif()
add_subdirectory("${CT2_SOURCE_DIR}" ct2 EXCLUDE_FROM_ALL)
add_library(studiosubtitle_classic_ct2 SHARED classic_mel.cpp classic_tokenizer.cpp classic_jni.cpp classic_long_jni.cpp)
target_link_libraries(studiosubtitle_classic_ct2 PRIVATE ctranslate2)
target_compile_options(studiosubtitle_classic_ct2 PRIVATE -fvisibility=hidden -ffp-contract=off)
target_link_options(studiosubtitle_classic_ct2 PRIVATE "-Wl,--exclude-libs,ALL"
  "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map" "-Wl,-z,max-page-size=16384" "-Wl,--no-undefined")


# Opt-in standalone QA only. The default app and its packaged JNI are unchanged.
option(STUDIO_CLASSIC_LARGE_V2_QA "Build isolated CT2 large-v2 smoke executable" OFF)
if(STUDIO_CLASSIC_LARGE_V2_QA)
  add_executable(studio_classic_large_v2_qa EXCLUDE_FROM_ALL
    "${CMAKE_CURRENT_SOURCE_DIR}/../../../../../tools/classic-balanced-large-v2-qa/android_smoke.cpp")
  target_link_libraries(studio_classic_large_v2_qa PRIVATE ctranslate2)
  target_compile_options(studio_classic_large_v2_qa PRIVATE -ffp-contract=off)
  target_link_options(studio_classic_large_v2_qa PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--no-undefined")
endif()
