#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${1:?SDK directory}"; ndk_version="${2:?NDK version}"; build="${3:?build directory}"; generated="${4:?JNI directory}"
ndk="$sdk/ndk/$ndk_version"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
cmake="$sdk/cmake/3.22.1/bin/cmake"; ninja="$sdk/cmake/3.22.1/bin/ninja"
test -x "$tools/llvm-strip" && test -x "$cmake" && test -x "$ninja"
bash "$root/scripts/prepare-firered-fbank.sh"
"$cmake" -S "$root/app/src/main/cpp/firered_fbank" -B "$build" -G Ninja "-DCMAKE_MAKE_PROGRAM=$ninja" \
  "-DFBANK_SOURCE_DIR=$root/third_party/kaldi-native-fbank" "-DKISSFFT_SOURCE_DIR=$root/third_party/firered-kissfft" \
  "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=arm64-v8a \
  -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release
"$cmake" --build "$build" --target studiosubtitle_firered_fbank --parallel 2
mkdir -p "$generated/arm64-v8a"
out="$generated/arm64-v8a/libstudiosubtitle_firered_fbank.so"
"$tools/llvm-strip" --strip-unneeded -o "$out" "$build/libstudiosubtitle_firered_fbank.so"
"$tools/llvm-readelf" -lW "$out" | awk '/^[[:space:]]*LOAD / {n++; if ($NF != "0x4000") bad=1} END {exit !(n&&!bad)}'
actual="$("$tools/llvm-readelf" --dyn-syms -W "$out" | awk '$5 == "GLOBAL" && $7 != "UND" && $7 != "ABS" {print $8}')"
test "$actual" = Java_com_studiosubtitle_StudioFidelityFireRedFeatures_nativeRawFbank
echo "FireRed Kaldi ABI: isolated exact JNI export, 16KiB ARM64."
