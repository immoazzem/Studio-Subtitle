#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d "${RUNNER_TEMP:?}/studio-clean-app.XXXXXXXX")"
sdk="${ANDROID_HOME:?}"
export GRADLE_USER_HOME="$root/gradle"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
avd=studio_clean_export_x86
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
mkdir -p "$ANDROID_AVD_HOME"
[[ "${GITHUB_ACTIONS:-}" = true && "${RUNNER_ENVIRONMENT:-}" = github-hosted ]]
sudo rm -rf -- /usr/share/dotnet /usr/local/lib/ghc /opt/ghc
set +o pipefail
yes | "$sdkmanager" --licenses >/dev/null
set -o pipefail
timeout 460 "$sdkmanager" --install platform-tools emulator 'platforms;android-35' 'build-tools;35.0.0' "$image"
cd "${GITHUB_WORKSPACE:?}"
python3 - <<'PY'
from pathlib import Path
def patch(file, replacements):
    p=Path(file)
    s=p.read_text()
    for old,new in replacements:
        assert s.count(old)==1, old
        s=s.replace(old,new)
    p.write_text(s)
patch('app/build.gradle.kts', [
    ('ndk { abiFilters += "arm64-v8a" }','ndk { abiFilters += "x86_64" }\n        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"'),
    ('dependencies {','dependencies {\n    androidTestImplementation("androidx.test.ext:junit:1.2.1")\n    androidTestImplementation("androidx.test:runner:1.6.2")'),
])
patch('app/src/main/java/com/studiosubtitle/StudioJobs.kt', [
    ('    fun prepareClassicCleanup() {','    internal suspend fun awaitCleanExportQaIdle() { work?.join() }\n\n    fun prepareClassicCleanup() {'),
])
PY
dest=app/src/androidTest/java/com/studiosubtitle
mkdir -p "$dest"
cp "$here/StudioCleanExportAppTest.kt" "$dest/"
timeout 1000 ./gradlew --no-daemon --max-workers=2 -PskipNative :app:assembleDebug :app:assembleDebugAndroidTest
cp app/build/outputs/apk/debug/app-debug.apk "$root/target.apk"
cp app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk "$root/tests.apk"
rm -rf -- "$GRADLE_USER_HOME" "$GITHUB_WORKSPACE/app/build"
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
    echo "Cleaned export Android trial requires 10 GiB available after SDK setup; found ${available:-unknown} MiB." >&2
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
if ! timeout 780 "$adb" -s "$ANDROID_SERIAL" shell -T am instrument -w -r -e class com.studiosubtitle.StudioCleanExportAppTest com.studiosubtitle.test/androidx.test.runner.AndroidJUnitRunner > "$root/instrument.log" 2>&1; then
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
allowed_names={"separateCleanedExportKeepsSavedTracks","emptyCleanupDoesNotPublish"}
for name,code in results:
    if name in allowed_names:
        print(f"Cleaned export app test {name}: status {code}")
print(f"Cleaned export app completion codes: {final}")
passed=len(results)==2 and {name for name,_ in results}==allowed_names and all(code==0 for _,code in results) and final==[-1]
if not passed:
    allowed={"StudioCleanExportAppTest","StudioClassicLongEngine","StudioClassicSileroAssets","StudioClassicPreviewAssets","StudioViewModel"}
    for line in data:
        frame=re.search(r"\bat com\.studiosubtitle\.([A-Za-z0-9_$]+)\.[A-Za-z0-9_$<>]+\([A-Za-z0-9_.-]+:([0-9]+)\)",line)
        if frame and frame[1].split("$",1)[0] in allowed:
            print("Studio stack frame %s:%d" % (frame[1].split("$",1)[0],int(frame[2])))
sys.exit(not passed)
PY
then
    echo STUDIO_CLEANED_EXPORT_APP_X86_PASS
else
    echo 'One or more Cleaned export product checks failed; raw instrumentation output withheld.' >&2
    exit 1
fi
