#!/usr/bin/env bash
set -euo pipefail
fixture="${1:?fixture directory}"
test "${GITHUB_REPOSITORY:-}" = immoazzem/Studio-Subtitle
test "${GITHUB_REF:-}" = refs/heads/feat/tinyasr-japanese
[[ -c /dev/kvm ]]
sudo chmod 666 /dev/kvm
export ANDROID_AVD_HOME="$RUNNER_TEMP/tinyasr-avds"
mkdir -p "$ANDROID_AVD_HOME"
echo no | avdmanager create avd -n tinyasr -k 'system-images;android-35;google_apis;x86_64' --force
export ANDROID_SERIAL=emulator-5554
"$ANDROID_HOME/emulator/emulator" -avd tinyasr -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -memory 3072 >"$RUNNER_TEMP/tinyasr-emulator.log" 2>&1 &
emu=$!
cleanup() {
  adb emu kill >/dev/null 2>&1 || true
  kill "$emu" >/dev/null 2>&1 || true
  wait "$emu" >/dev/null 2>&1 || true
}
trap cleanup EXIT
timeout 240 adb wait-for-device
timeout 240 bash -c 'until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done'
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell run-as com.studiosubtitle mkdir -p files/tinyasr-qa
for name in ja.tzf.gz silero_vad.onnx.gz canonical.wav; do
  adb shell -T "run-as com.studiosubtitle sh -c 'cat >files/tinyasr-qa/$name'" <"$fixture/$name"
done
# The ASR run is offline: the app receives only the two verified files and original WAV.
adb shell svc wifi disable
adb shell svc data disable
timeout 420 adb shell am instrument -w -r -e class com.studiosubtitle.TinyAsrJapaneseJourneyTest com.studiosubtitle.test/androidx.test.runner.AndroidJUnitRunner | tee "$RUNNER_TEMP/tinyasr-device-result.txt"
grep -F 'OK (1 test)' "$RUNNER_TEMP/tinyasr-device-result.txt"
grep -F 'TINYASR_JAPANESE_REAL_JOB_PASS' "$RUNNER_TEMP/tinyasr-device-result.txt" || {
  # Android println is commonly emitted to target logcat rather than runner output.
  adb logcat -d -s System.out:I | grep -F 'TINYASR_JAPANESE_REAL_JOB_PASS'
}
