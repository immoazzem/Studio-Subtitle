#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
sdk="${ANDROID_HOME:?}"
root="${RUNNER_TEMP:?}/ct2-qa"
remote=/data/local/tmp/studio-classic-ct2-qa
emulator="$sdk/emulator/emulator"
adb="$sdk/platform-tools/adb"
api=35
tools="$sdk/build-tools/35.0.0"
avd=studio_classic_ct2_art
image='system-images;android-35;google_apis;x86_64'
pack="${GITHUB_WORKSPACE:?}/tools/classic-ct2-qa"

test "$(uname -m)" = x86_64
mkdir -p "$root"/{model,fixture,dex,classes}
cp -r "$pack/spike" "$root/spike"
cp -r "$pack/frontend" "$root/frontend"
cp "$pack/neutral-ja.f32" "$root/fixture/neutral-ja.f32"
cd "$root"
git init -q src
git -C src fetch -q --depth=1 https://github.com/OpenNMT/CTranslate2.git 8d91aa08225004755360daa43deb62b35b1ed65d
git -C src checkout -q FETCH_HEAD
git -C src submodule update --init --depth=1 -- third_party/{cpu_features,spdlog,ruy}
git -C src/third_party/ruy submodule update --init --depth=1 -- third_party/cpuinfo
git -C src apply "$pack/ct2-android-affinity.patch"

api_base=https://huggingface.co/Systran/faster-whisper-tiny/resolve/d90ca5fe260221311c53c58e660288d3deb8d356
for f in config.json model.bin tokenizer.json vocabulary.txt; do
    curl --fail --location --silent --show-error --retry 2 --max-time 150 "$api_base/$f" -o "model/$f"
done
curl --fail --location --silent --show-error --retry 2 --max-time 60 \
    https://raw.githubusercontent.com/SYSTRAN/faster-whisper/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper/feature_extractor.py \
    -o feature_extractor.py
# Validate fixed fixture/source/model bytes. Skip generated Mel: its NumPy results may vary slightly by CPU.
grep -v 'fixture/mel.f32' "$pack/hashes.txt" | sha256sum --check --strict
python3 -m venv venv
venv/bin/pip -q install cmake==3.22.1 ninja==1.11.1.3 numpy==2.2.6 ctranslate2==4.8.3
venv/bin/python spike/oracle.py > "$root/oracle.log"
venv/bin/python - "$pack/oracle.json" <<'PY'
import json,sys
expected = json.load(open(sys.argv[1]))
new = json.load(open("fixture/oracle.json"))
assert new["ids"] == expected["ids"] and all(abs(new[k]-expected[k]) <= 5e-4 for k in ("score","no_speech"))
with open("fixture/expected.txt","w") as f:
    print(" ".join(map(str,expected["ids"])), file=f)
    print(expected["score"],expected["no_speech"],file=f)
assert list(map(int,open("fixture/prompt.txt").read().split())) == [50258,50266,50359]
PY
ndk="$sdk/ndk/27.2.12479018"
venv/bin/cmake -S spike -B build-android -G Ninja "-DCMAKE_MAKE_PROGRAM=$root/venv/bin/ninja" \
  "-DCT2_SOURCE_DIR=$root/src" "-DCMAKE_TOOLCHAIN_FILE=$ndk/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=x86_64 -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_shared \
  -DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON -DCMAKE_BUILD_TYPE=Release -DWITH_RUY=ON \
  -DWITH_MKL=OFF -DWITH_DNNL=OFF -DWITH_OPENBLAS=OFF -DWITH_CUDA=OFF -DWITH_HIP=OFF \
  -DBUILD_CLI=OFF -DBUILD_TESTS=OFF -DOPENMP_RUNTIME=NONE -DBUILD_SHARED_LIBS=OFF -DRUY_MINIMAL_BUILD=ON
venv/bin/cmake --build build-android --target studio-classic-ct2-spike --parallel 2
llvm="$ndk/toolchains/llvm/prebuilt/linux-x86_64"
"$llvm/bin/llvm-strip" --strip-unneeded build-android/libstudio-classic-ct2-spike.so
"$llvm/bin/llvm-readelf" -h build-android/libstudio-classic-ct2-spike.so | grep -E 'Machine:.*(X86-64|x86-64)'
javac --release 11 -d classes "$here/ClassicCt2Spike.java"
"$tools/d8" --min-api 26 --lib "$sdk/platforms/android-${api}/android.jar" --output dex \
    classes/com/studiosubtitle/qa/ClassicCt2Spike.class
(cd dex && zip -q qa.jar classes.dex)
export ANDROID_AVD_HOME="$root/avd"
mkdir -p "$ANDROID_AVD_HOME"
printf 'no\n' | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force \
    --name "$avd" --package "$image" --path "$ANDROID_AVD_HOME/$avd.avd"
test -r "$ANDROID_AVD_HOME/$avd.ini"
test -r "$ANDROID_AVD_HOME/$avd.avd/config.ini"
# Native linking and dex generation are finished. Keep only runtime inputs
# so the Android 35 emulator can allocate its minimum userdata image.
cp "$llvm/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$root/libc++_shared.so"
test -s "$root/libc++_shared.so"
rm -rf -- "$root/venv" "$root/src" "$root/build-android/ct2"
# This exact NDK was provisioned on the disposable GitHub runner for this job.
test "$(basename "$ndk")" = '27.2.12479018'
rm -rf -- "$ndk"
df -m "$ANDROID_AVD_HOME"
available=$(df -Pm "$ANDROID_AVD_HOME" | awk 'NR == 2 {print $4}')
if [[ ! "$available" =~ ^[0-9]+$ ]] || (( available < 7800 )); then
    echo "::error::Android 35 needs approximately 7.4 GiB free for userdata; got ${available:-unknown} MiB."
    exit 1
fi
"$emulator" -list-avds | grep -xF "$avd"
"$emulator" -accel-check
"$emulator" -avd "$avd" -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -accel on -memory 3072 -no-metrics > "$root/emulator.log" 2>&1 &
pid=$!
trap 'timeout 8 "$adb" -s emulator-5554 emu kill >/dev/null 2>&1 || true; kill "$pid" 2>/dev/null || true' EXIT
if ! timeout 260 bash -c '
  until [[ "$(timeout 5 "$1" -s emulator-5554 shell getprop sys.boot_completed 2>/dev/null | tr -d "\r")" = 1 ]]; do
    kill -0 "$2" 2>/dev/null || exit 1
    sleep 3
  done
' _ "$adb" "$pid"; then
    tail -n 80 "$root/emulator.log"
    exit 1
fi
test "$("$adb" -s emulator-5554 shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
"$adb" -s emulator-5554 shell mkdir -p "$remote"
"$adb" -s emulator-5554 push build-android/libstudio-classic-ct2-spike.so \
    "$root/libc++_shared.so" \
    dex/qa.jar fixture/{mel.f32,expected.txt,neutral-ja.f32} "$remote/"
"$adb" -s emulator-5554 push model "$remote/"
timeout 120 "$adb" -s emulator-5554 shell -T \
    "export LD_LIBRARY_PATH=$remote; export CLASSPATH=$remote/qa.jar; /system/bin/app_process64 /system/bin com.studiosubtitle.qa.ClassicCt2Spike $remote" \
    | tee "$root/android-art.log"
grep -xF 'CT2_X86_64_ANDROID_ART_PASS' "$root/android-art.log"
grep -xF 'CT2_X86_64_ANDROID_PCM_JA_CUE_PASS' "$root/android-art.log"
