#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${1:?SDK directory}"; ndk_version="${2:?NDK version}"; build="${3:?build directory}"; generated="${4:?JNI directory}"
ndk="$sdk/ndk/$ndk_version"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
cmake="$sdk/cmake/3.22.1/bin/cmake"
ninja="$sdk/cmake/3.22.1/bin/ninja"
test -x "$tools/llvm-strip"
test -x "$cmake" && test -x "$ninja"
test -d "$root/third_party/ctranslate2/.git" || { echo "Run scripts/prepare-classic-ct2.sh first." >&2; exit 1; }
bash "$root/scripts/prepare-classic-ct2.sh"
"$cmake" -S "$root/app/src/main/cpp/classic_ct2" -B "$build" -G Ninja "-DCMAKE_MAKE_PROGRAM=$ninja" \
    "-DCT2_SOURCE_DIR=$root/third_party/ctranslate2" "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_shared \
    -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release -DWITH_RUY=ON \
    -DWITH_MKL=OFF -DWITH_DNNL=OFF -DWITH_OPENBLAS=OFF -DWITH_CUDA=OFF -DWITH_HIP=OFF \
    -DBUILD_CLI=OFF -DBUILD_TESTS=OFF -DOPENMP_RUNTIME=NONE -DBUILD_SHARED_LIBS=OFF -DRUY_MINIMAL_BUILD=ON
"$cmake" --build "$build" --target studiosubtitle_classic_ct2 --parallel "${STUDIO_CT2_BUILD_JOBS:-2}"
mkdir -p "$generated/arm64-v8a"
out="$generated/arm64-v8a/libstudiosubtitle_classic_ct2.so"
"$tools/llvm-strip" --strip-unneeded -o "$out" "$build/libstudiosubtitle_classic_ct2.so"
"$tools/llvm-readelf" -lW "$out" | awk '/^[[:space:]]*LOAD / { n++; if ($NF != "0x4000") bad=1 } END { exit !(n && !bad) }'
actual="$("$tools/llvm-readelf" --dyn-syms -W "$out" | awk '$5 == "GLOBAL" && $7 != "UND" && $7 != "ABS" { print $8 }' | LC_ALL=C sort)"
expected="$(cat <<'EXPORTS'
Java_com_studiosubtitle_StudioClassicBalancedNative_nativeCloseCommittedSession
Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecode
Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecodeAligned
Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecodeCommitted
Java_com_studiosubtitle_StudioClassicBalancedNative_nativeDecodeCommittedSession
Java_com_studiosubtitle_StudioClassicBalancedNative_nativeOpenCommittedSession
Java_com_studiosubtitle_StudioClassicCt2_nativeTranscribe
Java_com_studiosubtitle_StudioClassicFasterNative_nativeDecodeAligned
Java_com_studiosubtitle_StudioClassicFasterNative_nativeDecodeAlignedSensitivity
Java_com_studiosubtitle_StudioClassicLongNative_close
Java_com_studiosubtitle_StudioClassicLongNative_decode
Java_com_studiosubtitle_StudioClassicLongNative_open
Java_com_studiosubtitle_StudioClassicLongNative_text
EXPORTS
)"
test "$actual" = "$expected"
echo "Classic CT2 ABI: 16 KiB load alignment, exact JNI export allowlist including separate Faster FST1 and explicit sensitivity."


