#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
abi="${1:?arm64-v8a or x86_64}"
ct2="$(realpath "${2:?prepared pinned CTranslate2}")"
mel="$(realpath "${3:?app/src/main/cpp/classic_ct2}")"
out="$(realpath -m "${4:?nonexistent output folder}")"
sdk="${ANDROID_HOME:?}"
[[ "$abi" = arm64-v8a || "$abi" = x86_64 ]]
[[ ! -e "$out" && "$(git -C "$ct2" rev-parse HEAD)" = 8d91aa08225004755360daa43deb62b35b1ed65d ]]
[[ "$(git hash-object "$mel/classic_mel.cpp")" = 3e4668caea368a9fb03babda1e8a858dd90b5814 ]]
[[ "$(git hash-object "$mel/classic_mel.h")" = c0e925f92a7f9c5e862ef38b974e92a6a422e9bd ]]
if [[ "$abi" = x86_64 ]]; then
    [[ "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" = 8a494eb1e158ec2050e5f699a504fbc9b896a43b ]]
fi
ndk="$sdk/ndk/27.2.12479018"
cmake="$sdk/cmake/3.22.1/bin/cmake"
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64"
"$cmake" -S "$here" -B "$out/build" -G Ninja "-DCMAKE_MAKE_PROGRAM=$sdk/cmake/3.22.1/bin/ninja" \
    "-DCT2_SOURCE_DIR=$ct2" "-DMEL_SOURCE_DIR=$mel" "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" \
    "-DANDROID_ABI=$abi" -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DWITH_RUY=ON -DRUY_MINIMAL_BUILD=ON \
    -DWITH_MKL=OFF -DWITH_DNNL=OFF -DWITH_OPENBLAS=OFF -DWITH_CUDA=OFF -DWITH_HIP=OFF \
    -DOPENMP_RUNTIME=NONE -DBUILD_CLI=OFF -DBUILD_TESTS=OFF
"$cmake" --build "$out/build" --target studio_tiny_cpu_probe --parallel 2
mkdir -p "$out/stage"
cp "$out/build/studio_tiny_cpu_probe" "$out/stage/"
machine=aarch64-linux-android; [[ "$abi" != x86_64 ]] || machine=x86_64-linux-android
cp "$llvm/sysroot/usr/lib/$machine/libc++_shared.so" "$out/stage/"
"$llvm/bin/llvm-readelf" -lW "$out/stage/studio_tiny_cpu_probe" | awk '/^[[:space:]]*LOAD / {n++; if($NF!="0x4000") bad=1} END {exit !(n&&!bad)}'
printf '%s\n' "$abi" > "$out/stage/abi"
