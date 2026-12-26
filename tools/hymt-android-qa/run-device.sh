#!/usr/bin/env bash
set -euo pipefail
# Launched inside a new disposable Linux network namespace; the host downloads one public
# file only *after* this script verifies Android resources and the actual picker flow.
run=$1
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:/usr/sbin:/usr/bin:/bin"
ip link set lo up
test "$(ip -o link show | awk -F ': ' '{print $2}' | xargs)" = "lo"
test -z "$(ip -4 route show default)$(ip -6 route show default)"
python3 - <<'PY'
import errno, socket
for family, dest in [(socket.AF_INET,("192.0.2.1",443)),(socket.AF_INET6,("2001:db8::1",443))]:
    with socket.socket(family) as s:
        s.settimeout(2)
        assert s.connect_ex(dest) in (errno.ENETUNREACH,errno.EADDRNOTAVAIL), "non-loopback route exists"
print("Emulator + adb process namespace: only loopback, no IPv4/IPv6 default, nonlocal sockets unreachable.")
PY
# Keep the runner's original KVM/host network permissions unchanged.
test -c /dev/kvm
emulator -avd hymt -no-window -no-audio -no-snapshot -no-boot-anim -partition-size 8192 \
  -memory 5120 -cores 2 -gpu swiftshader_indirect > "$run/hymt-emulator.log" 2>&1 &
emu=$!
trap 'status=$?; if [ "$status" -ne 0 ]; then tail -35 "$run/hymt-emulator.log"; adb logcat -d -s StudioRealHyMT:I AndroidRuntime:E libc:F DEBUG:F ActivityManager:I 2>/dev/null | tail -90 || true; fi; kill "$emu" 2>/dev/null || true' EXIT
timeout 300 adb wait-for-device
timeout 300 bash -c 'until adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
android_sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
android_abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
guest_mem=$(adb shell cat /proc/meminfo | tr -d '\r' | awk '/^MemAvailable:/ {print $2}')
guest_disk=$(adb shell df -k /data | tr -d '\r' | awk 'END {print $4}')
echo "Android api=$android_sdk ABI=$android_abi heap=$(adb shell getprop dalvik.vm.heapgrowthlimit) available-KiB=$guest_mem free-data-KiB=$guest_disk"
[[ "$android_sdk" == 35 && "$android_abi" == x86_64 ]]
(( guest_mem >= 2359296 && guest_disk >= 2097152 ))
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
app=com.studiosubtitle
folder=/sdcard/Download/StudioProjectQa
device=/sdcard/Android/data/com.studiosubtitle/files/studio-models
weight=Hy-MT2-1.8B-Q4_K_M.gguf
adb shell mkdir -p "$folder"
adb push tools/hymt-android-qa/HyMT-neutral.srt "$folder/HyMT-neutral.srt"
adb shell run-as "$app" mkdir -p cache
adb shell -T "run-as $app sh -c 'cat > cache/hymt-qa-original.srt'" < tools/hymt-android-qa/HyMT-neutral.srt
scenario() {
  local method=$1 marker=$2
  adb shell am force-stop "$app"
  if adb shell pidof "$app" | grep -q '[0-9]'; then echo 'Force-stop not witnessed'; return 1; fi
  adb logcat -c
  timeout 540 adb shell am instrument -w -e realHyMt pinned-offline -e class "com.studiosubtitle.RealHyMtOfflineJourneyTest#$method" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$run/$method.log"
  adb logcat -d -s StudioRealHyMT:I | tee "$run/$method.device"
  grep -Eq '^OK \(1 test\)' "$run/$method.log"
  grep -Fq "$marker" "$run/$method.device"
}
scenario realPickerImportAndDeclineMissingWeights 'PASS real Files picker'
# Exercise exactly the provisioning path using a small harmless probe before ANY weight transfer.
adb shell -T "run-as $app sh -c 'cat > $device/.qa-storage-probe'" < tools/hymt-android-qa/HyMT-neutral.srt
adb exec-out "run-as $app cat $device/.qa-storage-probe" | cmp - tools/hymt-android-qa/HyMT-neutral.srt
adb shell run-as "$app" rm "$device/.qa-storage-probe"
echo "Real user entry and storage probe passed. Guest ready for one pinned file."
touch "$run/hymt-guest-ready"
for ((n=0;n<450;n++)); do
  [[ -f "$run/hymt-verified" ]] && break
  [[ ! -f "$run/hymt-download-failed" ]] || exit 1
  sleep 1
done
test -f "$run/hymt-verified"
timeout 240 adb shell -T "run-as $app sh -c 'cat > $device/$weight'" < "$run/hymt-verified"
test "$(adb shell run-as "$app" stat -c %s "$device/$weight" | tr -d '\r')" = 1133080448
echo '1,133,080,448 bytes staged; the next ordinary Translate button performs independent device-side verification.'
scenario translateWithOfficialWeightsAndSaveGeneratedEnglish 'PASS official verified-FD decode'
scenario forceStoppedAppReopensShowsAndExportsExactGeneratedTrack 'PASS true force-stop/cold reopen'
adb exec-out cat "$folder/HyMT-neutral.srt" | cmp - tools/hymt-android-qa/HyMT-neutral.srt
echo '3/3 positive device markers. Original picker document is byte-for-byte unchanged. No cloud/model endpoint was reachable by the emulator.'
