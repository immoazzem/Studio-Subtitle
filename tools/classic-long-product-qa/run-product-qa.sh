#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d "${RUNNER_TEMP:?}/studio-long-app.XXXXXXXX")"
sdk="${ANDROID_HOME:?}"
export GRADLE_USER_HOME="$root/gradle"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
fixture_root="${GITHUB_WORKSPACE:?}/.classic-existing-fixture"
avd=studio_classic_long_app_x86
image='system-images;android-35;google_apis;x86_64'
pid=
export ANDROID_SERIAL=emulator-5554 ANDROID_AVD_HOME="$root/avd"
cleanup() {
    if [[ -n "$pid" ]]; then
        timeout 8 "$adb" -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1 || true
        kill "$pid" 2>/dev/null || true
    fi
    rm -rf -- "$root"
}
trap cleanup EXIT
[[ "$(uname -m)" = x86_64 && -r /dev/kvm && -w /dev/kvm ]]
mkdir -p "$root"/{payload/model,jars} "$ANDROID_AVD_HOME"
test "$(git -C "$fixture_root" rev-parse HEAD)" = 01dd5115cc319bd027660a73f8174894aa9998aa
cp "$fixture_root/tools/classic-ct2-qa/neutral-ja.f32" "$root/payload/"
echo "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  $root/payload/neutral-ja.f32" | sha256sum --check --strict
rm -rf -- "$fixture_root"

# Fresh GitHub-hosted runner only. Reclaim baked, unrelated toolchains first,
# rather than shrinking /data below API 35's effective minimum.
[[ "${GITHUB_ACTIONS:-}" = true && "${RUNNER_ENVIRONMENT:-}" = github-hosted ]]
sudo rm -rf -- /usr/share/dotnet /usr/local/lib/ghc /opt/ghc
for candidate in "$sdk"/ndk/*; do
    [[ -d "$candidate" && "${candidate##*/}" != 27.2.12479018 ]] || continue
    sudo rm -rf -- "$candidate"
done
set +o pipefail
yes | "$sdkmanager" --licenses >/dev/null
set -o pipefail
timeout 460 "$sdkmanager" --install platform-tools emulator 'platforms;android-35' 'build-tools;35.0.0' \
    'ndk;27.2.12479018' 'cmake;3.22.1' "$image"

download() {
    curl --proto '=https' --proto-redir '=https' --fail --silent --show-error --location \
        --retry 2 --retry-max-time 180 --max-time 150 "$1" --output "$2"
}
maven=https://repo.maven.apache.org/maven2
artifact() {
    local path="$1" hash="$2" file="$root/jars/${1##*/}"
    download "$maven/$path" "$file"
    echo "$hash  $file" | sha256sum --check --strict
}
artifact com/microsoft/onnxruntime/onnxruntime-android/1.32.0/onnxruntime-android-1.32.0.aar 8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628
tiny=https://huggingface.co/Systran/faster-whisper-tiny/resolve/d90ca5fe260221311c53c58e660288d3deb8d356
for file in model.bin config.json vocabulary.txt tokenizer.json; do
    download "$tiny/$file" "$root/payload/model/$file"
done
download https://raw.githubusercontent.com/SYSTRAN/faster-whisper/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper/assets/silero_vad_v6.onnx "$root/payload/silero.onnx"
(cd "$root/payload"; sha256sum --check --strict "$here/payload.sha256")
cd "$GITHUB_WORKSPACE"
# Refuse every production build-source change before applying the local-only test overlay.
while read -r sha path; do [[ "$(git rev-parse "HEAD:$path")" = "$sha" ]]; done <<'BASE'
7b0a5eda11a926ada16a66152a34c4e1842c0401 app
632235d51d221ece0b9a8dd67abd10a4d0d2ceb8 scripts
fc735bc517077518748796a899ccc0193c03a0b4 gradle
232d41ab53b70f3804acf8855010ac83d1ff82b6 build.gradle.kts
2430f7ad2eea8cb2f5f18dc918246e09626d8687 gradle.properties
d95bf6131dc41079a1665889f84d4cfec92a2bc1 gradlew
1eb7c77e04e6270ffc7513a4a88a6451c456b199 settings.gradle.kts
BASE
timeout 620 bash "$here/prepare-product-qa.sh" "$GITHUB_WORKSPACE" "$root/payload" "$root/native"
timeout 880 ./gradlew --no-daemon --max-workers=2 -PskipNative :app:assembleDebug :app:assembleDebugAndroidTest
apk=app/build/outputs/apk/debug/app-debug.apk
testapk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
test -s "$apk" && test -s "$testapk"
mapfile -t resolved < <(find "$GRADLE_USER_HOME/caches/modules-2/files-2.1/com.microsoft.onnxruntime/onnxruntime-android/1.32.0" -type f -name 'onnxruntime-android-1.32.0.aar')
[[ "${#resolved[@]}" = 1 ]]
cmp -s "${resolved[0]}" "$root/jars/onnxruntime-android-1.32.0.aar"
listing="$(unzip -Z1 "$apk")"
for path in lib/x86_64/libstudiosubtitle_classic_ct2.so lib/x86_64/libonnxruntime.so lib/x86_64/libonnxruntime4j_jni.so; do
    grep -xF "$path" <<< "$listing" >/dev/null
done
cp "$apk" "$root/target.apk"
cp "$testapk" "$root/tests.apk"
cd "$root"
rm -rf -- "$root/native" "$GRADLE_USER_HOME" "$GITHUB_WORKSPACE/third_party/ctranslate2" "$GITHUB_WORKSPACE/app/build"
rm -rf -- "$sdk/ndk/27.2.12479018"
abi_root="$sdk/system-images/android-35/google_apis/x86_64"
test -f "$abi_root/system.img"
printf 'no\n' | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force \
    --name "$avd" --package "$image" --path "$ANDROID_AVD_HOME/$avd.avd"
test -r "$ANDROID_AVD_HOME/$avd.ini"
test -r "$ANDROID_AVD_HOME/$avd.avd/config.ini"
"$emulator" -list-avds | grep -xF "$avd"
"$emulator" -accel-check
available="$(df -Pm "$ANDROID_AVD_HOME" | awk 'NR == 2 {print $4}')"
if [[ ! "$available" =~ ^[0-9]+$ ]] || (( available < 10240 )); then
    echo "Classic long Android trial requires 10 GiB available after SDK setup; found ${available:-unknown} MiB." >&2
    exit 1
fi
"$emulator" -avd "$avd" -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -accel on -memory 3072 > "$root/emulator.log" 2>&1 &
pid=$!
ready=false
for ((attempt=0; attempt<65; attempt++)); do
    kill -0 "$pid" 2>/dev/null || break
    if [[ "$(timeout 3 "$adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = 1 ]]; then
        ready=true; break
    fi
    sleep 2
done
if [[ "$ready" != true ]]; then
    tail -n 80 "$root/emulator.log" >&2
    exit 1
fi
app=com.studiosubtitle
timeout 90 "$adb" -s "$ANDROID_SERIAL" install "$root/target.apk"
timeout 60 "$adb" -s "$ANDROID_SERIAL" install "$root/tests.apk"
# Keep full instrumentation output ephemeral: never publish recognized text or failure diffs.
if ! timeout 780 "$adb" -s "$ANDROID_SERIAL" shell -T am instrument -w -r -e class com.studiosubtitle.StudioClassicLongProductTest com.studiosubtitle.test/androidx.test.runner.AndroidJUnitRunner > "$root/instrument.log" 2>&1; then
    echo 'App instrumentation failed or timed out; no subtitle output retained.' >&2
    exit 1
fi
# Only numeric status codes, test identifiers, and controlled class/line frames are
# eligible for output; exception text, recognized cues and all raw logs stay local.
if python3 - "$root/instrument.log" <<'PY'
import re, sys
data=open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
pending=None
results=[]
for line in data:
    match=re.fullmatch(r"INSTRUMENTATION_STATUS: test=([A-Za-z][A-Za-z0-9_]{0,100})", line)
    if match:
        pending=match[1]
    code=re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?[0-9]+)", line)
    if code:
        num=int(code[1])
        if pending is not None and num != 1:
            results.append((pending,num))
            pending=None
final=[int(m[1]) for line in data if (m:=re.fullmatch(r"INSTRUMENTATION_CODE: (-?[0-9]+)",line))]
allowed_names={"actualProductSavesMeasuredJapaneseAndReloads","actualProductCancelBeforeSave"}
for name,code in results:
    if name in allowed_names:
        print(f"Studio long product test {name}: status {code}")
print(f"Studio long product completion codes: {final}")
passed=len(results)==2 and {name for name,_ in results}==allowed_names and all(code==0 for _,code in results) and final==[-1]
if not passed:
    allowed={"StudioClassicLongProductTest","StudioClassicLongEngine","StudioClassicSileroAssets","StudioClassicPreviewAssets","StudioViewModel"}
    for line in data:
        frame=re.search(r"\bat com\.studiosubtitle\.([A-Za-z0-9_$]+)\.[A-Za-z0-9_$<>]+\([A-Za-z0-9_.-]+:([0-9]+)\)",line)
        if frame and frame[1].split("$",1)[0] in allowed:
            print("Studio stack frame %s:%d" % (frame[1].split("$",1)[0],int(frame[2])))
sys.exit(not passed)
PY
then
    echo STUDIO_CLASSIC_LONG_RELEASE_X86_PRODUCT_PASS
else
    echo 'One or more Classic long product checks failed; raw instrumentation output withheld.' >&2
    exit 1
fi
# Product long assertions passed. The exact short SAF regression starts fresh via pm clear.
# Match the known-good touch coordinates of the pinned system-picker test.
timeout 15 "$adb" -s "$ANDROID_SERIAL" shell input keyevent KEYCODE_WAKEUP
timeout 15 "$adb" -s "$ANDROID_SERIAL" shell wm dismiss-keyguard
timeout 15 "$adb" -s "$ANDROID_SERIAL" shell wm size 900x1950
timeout 15 "$adb" -s "$ANDROID_SERIAL" shell wm density 360
for scale in window_animation_scale transition_animation_scale animator_duration_scale; do
    timeout 15 "$adb" -s "$ANDROID_SERIAL" shell settings put global "$scale" 0
done
PATH="$(dirname "$adb"):$PATH" bash "$here/run-short-saf-qa.sh" "$root/target.apk" "$root/payload" "$root/short-saf"
