#!/usr/bin/env bash
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
sdk="$1"
ndk="$sdk/ndk/$2"
cmake="$sdk/cmake/3.22.1/bin/cmake"
ninja="$sdk/cmake/3.22.1/bin/ninja"
build_dir="$3"
artifacts="$4"
source_dir="$repo/third_party/llama.cpp"
if [[ ! -f "$source_dir/include/llama.h" ]]; then
    printf '%s\n' "Run bash scripts/prepare-llama.sh before building the Android text translator." >&2
    exit 1
fi
# Separate CMake tree keeps the two independent ggml copies and target lists apart.
"$cmake" -S "$repo/app/src/main/cpp/translator" -B "$build_dir" -G Ninja \
    -DCMAKE_MAKE_PROGRAM="$ninja" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release -DSTUDIO_LLAMA_SOURCE="$source_dir"
"$cmake" --build "$build_dir" --parallel "${STUDIO_BUILD_JOBS:-4}" --target studiosubtitle_translate
mkdir -p "$artifacts/arm64-v8a"
cp "$build_dir/libstudiosubtitle_translate.so" "$artifacts/arm64-v8a/libstudiosubtitle_translate.so"
