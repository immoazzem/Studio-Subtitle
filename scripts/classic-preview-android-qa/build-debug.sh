#!/usr/bin/env bash
set -euo pipefail
sdk="${ANDROID_HOME:?}"
ndk=27.2.12479018
qa_jni="$PWD/build/classic-qa-jni"
bash scripts/prepare-classic-ct2.sh
ct2="$PWD/third_party/ctranslate2"
# CTranslate2's x86 CPU dispatch uses this exact gitlink; ARM does not.
git -C "$ct2" submodule update --init --depth=1 -- third_party/cpu_features
expected_cpu_features=$(git -C "$ct2" ls-tree HEAD third_party/cpu_features | awk '{print $3}')
test -n "$expected_cpu_features"
test "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" = "$expected_cpu_features"
test -f "$ct2/third_party/cpu_features/CMakeLists.txt"
# Reuse the exact production C++ target and CT2 dependencies; override ABI only in the disposable checkout.
sed 's/arm64-v8a/x86_64/g' scripts/build-android-classic-ct2.sh > scripts/.qa-build-classic-x86.sh
cmake_file=app/src/main/cpp/classic_ct2/CMakeLists.txt
grep -Fxq 'if(NOT ANDROID OR NOT ANDROID_ABI STREQUAL "arm64-v8a")' "$cmake_file"
restore_native_build() {
    git show "HEAD:$cmake_file" > "$cmake_file"
    rm -f scripts/.qa-build-classic-x86.sh
}
trap restore_native_build EXIT
sed -i 's/ANDROID_ABI STREQUAL "arm64-v8a"/ANDROID_ABI STREQUAL "x86_64"/' "$cmake_file"
bash scripts/.qa-build-classic-x86.sh "$sdk" "$ndk" "$PWD/build/classic-qa-native" "$qa_jni"
restore_native_build
trap - EXIT
git diff --exit-code -- "$cmake_file"
x86=app/src/main/jniLibs/x86_64
mkdir -p "$x86"
cp "$qa_jni/x86_64/libstudiosubtitle_classic_ct2.so" "$x86/"
cp "$sdk/ndk/$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$x86/"
grep -Fq 'abiFilters += "arm64-v8a"' app/build.gradle.kts
sed -i 's/abiFilters += "arm64-v8a"/abiFilters += "x86_64"/' app/build.gradle.kts
bash ./gradlew -PskipNative :app:assembleDebug
apk=app/build/outputs/apk/debug/app-debug.apk
unzip -Z1 "$apk" | grep -Fx 'lib/x86_64/libstudiosubtitle_classic_ct2.so'
unzip -Z1 "$apk" | grep -Fx 'lib/x86_64/libc++_shared.so'
if unzip -Z1 "$apk" | grep -q '^lib/arm64-v8a/'; then echo 'ARM ABI in x86 QA APK' >&2; exit 1; fi
cmp "$x86/libstudiosubtitle_classic_ct2.so" <(unzip -p "$apk" lib/x86_64/libstudiosubtitle_classic_ct2.so)
"$sdk/ndk/$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf" -hW "$x86/libstudiosubtitle_classic_ct2.so" | grep 'X86-64'
"$sdk/build-tools/35.0.0/zipalign" -c -P 16 -v 4 "$apk" >/dev/null
