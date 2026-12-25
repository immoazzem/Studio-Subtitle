#!/usr/bin/env bash
set -euo pipefail
root="$PWD";dest="$root/app/build/generated/fidelity-emulator-jni/x86_64";mkdir -p "$dest"
# Use the preinstalled runner NDK: never download a second NDK for x86 emulator verification.
ndk="$(find "$ANDROID_HOME/ndk" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)"
test -f "$ndk/build/cmake/android.toolchain.cmake";echo "QA emulator NDK: $(basename "$ndk")"
bash scripts/prepare-firered-fbank.sh
for component in fidelity_logmel firered_fbank; do
  out="$RUNNER_TEMP/native-$component"
  cmake -G Ninja -S "app/src/main/cpp/$component" -B "$out" -DCMAKE_BUILD_TYPE=Release \
    "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" -DANDROID_ABI=x86_64 \
    -DANDROID_PLATFORM=android-28 -DANDROID_STL=c++_static -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    "-DFBANK_SOURCE_DIR=$root/third_party/kaldi-native-fbank" "-DKISSFFT_SOURCE_DIR=$root/third_party/firered-kissfft"
  cmake --build "$out" --parallel 2
  find "$out" -maxdepth 1 -name 'libstudiosubtitle_*.so' -exec cp {} "$dest/" \;
done
test -s "$dest/libstudiosubtitle_fidelity_mel.so" && test -s "$dest/libstudiosubtitle_firered_fbank.so"
