#!/usr/bin/env bash
# Dedicated standard public CI API35/x86_64, no model files staged to the app.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
test "${GITHUB_REPOSITORY:-}" = immoazzem/Studio-Subtitle
test "${GITHUB_REF:-}" = refs/heads/qa/tinyasr-multichunk-readback
python3 - <<'PY'
import json, os
e=json.load(open(os.environ["GITHUB_EVENT_PATH"]))
assert e["repository"]["full_name"]=="immoazzem/Studio-Subtitle" and e["repository"]["private"] is False
assert e["repository"]["visibility"]=="public" and e["ref"]==os.environ["GITHUB_REF"]
PY
[[ -c /dev/kvm ]]
test -x "$ANDROID_HOME/emulator/emulator"
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
adb start-server >/dev/null
test -z "$(adb devices | sed '1d' | sed '/^[[:space:]]*$/d')"
# Fresh dedicated disposable runner, as in the preceding successful API35 gate.
kvm_launch=()
if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
  test "$(stat -c %G /dev/kvm)" = kvm
  kvm_launch=(sudo -n --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME -u "$(id -un)" -g kvm --)
fi
export ANDROID_AVD_HOME="$RUNNER_TEMP/tinyasr-roundtrip-avds"
mkdir "$ANDROID_AVD_HOME"
printf 'no\n' | timeout 120 avdmanager create avd -n tinyasr-roundtrip -k 'system-images;android-35;google_apis;x86_64' --force
export ANDROID_SERIAL=emulator-5554
emu=
cleanup() {
  if [[ -n "$emu" ]]; then
    if [[ "$(adb devices | sed '1d' | sed '/^[[:space:]]*$/d')" == "$ANDROID_SERIAL"$'\tdevice' ]]; then
      adb emu kill >/dev/null 2>&1 || true
    fi
    kill "$emu" >/dev/null 2>&1 || true
    wait "$emu" >/dev/null 2>&1 || true
  fi
}
trap cleanup EXIT
"${kvm_launch[@]}" "$ANDROID_HOME/emulator/emulator" -avd tinyasr-roundtrip -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -memory 3072 -partition-size 8192 >"$RUNNER_TEMP/tinyasr-roundtrip-emulator.log" 2>&1 &
emu=$!
timeout 240 adb wait-for-device
timeout 240 bash -c 'until [ "$(adb shell getprop sys.boot_completed | tr -d "\r")" = 1 ]; do sleep 2; done'
test "$(adb devices | sed '1d' | sed '/^[[:space:]]*$/d')" = "$ANDROID_SERIAL"$'\tdevice'
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
test "$(adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 || test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test -z "$(adb reverse --list)" && test -z "$(adb forward --list)"
test -z "$(adb shell cmd package list packages com.studiosubtitle)"
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
python3 -B tools/tinyasr-qa/chunks/host.py
