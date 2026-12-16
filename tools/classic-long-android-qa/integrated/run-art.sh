#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
overlay="$(realpath "${1:?directory of exact prerequisite sources}")"
payload="$(realpath "${2:?directory of independently preloaded fixture and models}")"
ct2="$(realpath "${3:?prepared pinned CT2 checkout}")"
aar="$(realpath "${4:?exact Android ORT 1.32.0 AAR}")"
work="$(realpath -m "${5:?fresh private work directory}")"
stdlib="$(realpath "${KOTLIN_STDLIB_JAR:?pin Kotlin stdlib 2.0.21}")"
[[ "$(sha256sum "$aar" | cut -d' ' -f1)" == 8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628 ]]
[[ "$(sha256sum "$stdlib" | cut -d' ' -f1)" == f31cc53f105a7e48c093683bbd5437561d1233920513774b470805641bedbc09 ]]
sdk="${ANDROID_HOME:?}"; serial="${ANDROID_SERIAL:?select the isolated Android x86_64 emulator}"
adb="$sdk/platform-tools/adb"; sdkjar="$sdk/platforms/android-35/android.jar"; tools="$sdk/build-tools/35.0.0"
ndk="$sdk/ndk/27.2.12479018"; cmake="$sdk/cmake/3.22.1/bin/cmake"; ninja="$sdk/cmake/3.22.1/bin/ninja"
[[ "$(uname -m)" == x86_64 && "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$(timeout 8 "$adb" -s "$serial" shell getprop ro.product.cpu.abi | tr -d '\r')" == x86_64 ]]
[[ "$(timeout 8 "$adb" -s "$serial" shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
[[ "$(git -C "$ct2" rev-parse HEAD)" == 8d91aa08225004755360daa43deb62b35b1ed65d ]]
[[ "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" == 8a494eb1e158ec2050e5f699a504fbc9b896a43b ]]
while read -r sha file; do
    [[ "$(git hash-object --no-filters "$overlay/$file")" == "$sha" ]] || { echo "Overlay mismatch: $file" >&2; exit 1; }
done < "$here/overlay.sha1"
(cd "$payload"; sha256sum --check --strict "$here/payload.sha256")
[[ ! -e "$work" ]]; mkdir -p "$work"/{classes,dex,native,stage}
unzip -p "$aar" classes.jar > "$work/ort.jar"
for lib in libonnxruntime.so libonnxruntime4j_jni.so; do
    unzip -p "$aar" "jni/x86_64/$lib" > "$work/stage/$lib"; test -s "$work/stage/$lib"
done
java -version
kotlinc -version 2>&1 | grep -F '2.0.21'
javac --release 11 -d "$work/classes" "$overlay/StudioClassicTrialNative.java"
kotlinc -jvm-target 17 -classpath "$sdkjar:$work/classes:$work/ort.jar" -d "$work/qa-kotlin.jar" \
    "$here/ClassicLongArt.kt" "$overlay"/{StudioSileroV6Frames,StudioSileroV6Spans,StudioClassicSpeechMap,StudioClassicSeek,StudioClassicLongTrial,StudioSileroV6TrialOrt,StudioClassicCt2,Subtitle}.kt
"$tools/d8" --min-api 28 --lib "$sdkjar" --output "$work/dex" "$work/qa-kotlin.jar" "$work/ort.jar" \
    "$stdlib" "$work/classes/com/studiosubtitle/StudioClassicTrialNative.class" \
    "$work/classes/com/studiosubtitle/StudioClassicTrialNative\$Control.class"
(cd "$work/dex"; zip -q "$work/stage/qa.jar" classes*.dex)
"$cmake" -S "$here" -B "$work/native" -G Ninja "-DCMAKE_MAKE_PROGRAM=$ninja" \
    "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" "-DCT2_SOURCE_DIR=$ct2" "-DOVERLAY=$overlay" \
    -DANDROID_ABI=x86_64 -DANDROID_PLATFORM=android-28 -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON \
    -DANDROID_STL=c++_shared -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=OFF \
    -DWITH_RUY=ON -DWITH_MKL=OFF -DWITH_CUDA=OFF -DWITH_HIP=OFF -DWITH_DNNL=OFF -DWITH_OPENBLAS=OFF \
    -DOPENMP_RUNTIME=NONE -DBUILD_CLI=OFF -DBUILD_TESTS=OFF -DRUY_MINIMAL_BUILD=ON
"$cmake" --build "$work/native" --target trial_ct2 --parallel 2
cp "$work/native/libtrial_ct2.so" "$work/stage/"
cp "$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$work/stage/"
remote="/data/local/tmp/studio-long-art-$$"
trap 'timeout 12 "$adb" -s "$serial" shell rm -rf "$remote" >/dev/null 2>&1 || true' EXIT
timeout 12 "$adb" -s "$serial" shell mkdir "$remote"
timeout 120 "$adb" -s "$serial" push "$work/stage/." "$remote/"
timeout 150 "$adb" -s "$serial" push "$payload/model" "$payload/silero.onnx" "$payload/neutral-ja.f32" "$remote/"
timeout 240 "$adb" -s "$serial" shell -T "export LD_LIBRARY_PATH=$remote CLASSPATH=$remote/qa.jar; /system/bin/app_process64 -Djava.library.path=$remote /system/bin com.studiosubtitle.ClassicLongArt $remote" | tee "$work/trial.log"
grep -xF CT2_CLASSIC_LONG_ANDROID_ART_PCM_PASS "$work/trial.log"
