cmake_minimum_required(VERSION 3.22)
project(studio_firered_fbank LANGUAGES C CXX)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(KALDI_NATIVE_FBANK_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(KALDI_NATIVE_FBANK_BUILD_PYTHON OFF CACHE BOOL "" FORCE)
set(KALDI_NATIVE_FBANK_ENABLE_CHECK OFF CACHE BOOL "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
if(NOT IS_DIRECTORY "${FBANK_SOURCE_DIR}/kaldi-native-fbank/csrc" OR
   NOT IS_DIRECTORY "${KISSFFT_SOURCE_DIR}/LICENSES")
    message(FATAL_ERROR "Run scripts/prepare-firered-fbank.sh before building.")
endif()
# Locked to the exact upstream dependency revision; no CMake fallback download.
set(FETCHCONTENT_SOURCE_DIR_KISSFFT "${KISSFFT_SOURCE_DIR}" CACHE PATH "" FORCE)
add_subdirectory("${FBANK_SOURCE_DIR}" "${CMAKE_CURRENT_BINARY_DIR}/fbank" EXCLUDE_FROM_ALL)
add_library(studiosubtitle_firered_fbank SHARED firered_fbank_jni.cpp)
target_include_directories(studiosubtitle_firered_fbank PRIVATE "${FBANK_SOURCE_DIR}")
target_link_libraries(studiosubtitle_firered_fbank PRIVATE kaldi-native-fbank-core)
if(NOT ANDROID)
    find_package(JNI REQUIRED COMPONENTS JVM)
    target_include_directories(studiosubtitle_firered_fbank PRIVATE ${JNI_INCLUDE_DIRS})
endif()
# Precise upstream float operations; neither fast-math nor architecture tuning.
target_link_options(studiosubtitle_firered_fbank PRIVATE
    "-Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map"
    "-Wl,--exclude-libs,ALL" "-Wl,-z,max-page-size=16384")
