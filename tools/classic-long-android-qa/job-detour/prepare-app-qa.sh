#!/usr/bin/env bash
set -euo pipefail
root="$(cd "${1:?disposable checkout}" && pwd)"
cd "$root"
sdk="${ANDROID_HOME:?}"
native_work="$(realpath -m "${2:?fresh out-of-tree native work dir}")"
[[ ! -e "$native_work" && "$(uname -m)" = x86_64 ]]
qa="$root/tools/classic-long-android-qa"
art="$qa/integrated"
jobs="$qa/job-detour"
[[ "$(git hash-object app/build.gradle.kts)" = 8cf546bb977e136bd49ef7b973d4ed07da05ac83 ]]
while read -r sha name; do [[ "$(git hash-object "$art/overlay/$name")" = "$sha" ]]; done < "$art/overlay.sha1"
bash scripts/prepare-classic-ct2.sh
ct2="$root/third_party/ctranslate2"
git -C "$ct2" submodule update --init --depth=1 -- third_party/cpu_features
[[ "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" = 8a494eb1e158ec2050e5f699a504fbc9b896a43b ]]
ndk="$sdk/ndk/27.2.12479018"
cmake="$sdk/cmake/3.22.1/bin/cmake"
"$cmake" -S "$art" -B "$native_work" -G Ninja "-DCMAKE_MAKE_PROGRAM=$sdk/cmake/3.22.1/bin/ninja" \
 -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" -DCT2_SOURCE_DIR="$ct2" -DOVERLAY="$art/overlay" \
 -DANDROID_ABI=x86_64 -DANDROID_PLATFORM=android-28 -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DANDROID_STL=c++_shared \
 -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF -DWITH_RUY=ON -DWITH_MKL=OFF -DWITH_CUDA=OFF -DWITH_HIP=OFF \
 -DWITH_DNNL=OFF -DWITH_OPENBLAS=OFF -DOPENMP_RUNTIME=NONE -DBUILD_CLI=OFF -DBUILD_TESTS=OFF -DRUY_MINIMAL_BUILD=ON
"$cmake" --build "$native_work" --target trial_ct2 --parallel 2
python3 "$jobs/apply.py" --checkout "$root"
target=app/src/androidTest/java/com/studiosubtitle
jni=app/src/main/jniLibs/x86_64
mkdir -p "$target" "$jni"
cp "$art/overlay/"{StudioClassicTrialNative.java,StudioSileroV6Frames.kt,StudioSileroV6Spans.kt,StudioClassicSpeechMap.kt,StudioClassicSeek.kt,StudioClassicLongTrial.kt,StudioSileroV6TrialOrt.kt} "$target/"
cp "$jobs/"{ClassicLongJobCoordinator.kt,StudioClassicLongJobDetourTest.kt} "$target/"
cp "$native_work/libtrial_ct2.so" "$jni/"
cp "$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$jni/"
python3 - <<'PY'
from pathlib import Path
p=Path('app/build.gradle.kts')
s=p.read_text()
assert s.count('ndk { abiFilters += "arm64-v8a" }')==1 and s.count('dependencies {')==1
s=s.replace('ndk { abiFilters += "arm64-v8a" }','ndk { abiFilters += "x86_64" }\n        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"')
p.write_text(s.replace('dependencies {', '''dependencies {
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")'''))
PY
echo 'Disposable checkout only: ./gradlew -PskipNative :app:assembleDebug :app:assembleDebugAndroidTest'
