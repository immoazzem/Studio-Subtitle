#!/usr/bin/env bash
set -euo pipefail
# Launched inside a new disposable Linux network namespace; the host downloads two bounded public
# model files only *after* this script verifies Android resources and the actual picker flow.
run=$1
mode=${2:-pinned-offline}
case "$mode" in
  pinned-offline) source="$run/permitted-neutral.wav"; title=Gap-year.wav; deadline=540;;
  control-no-weights) source="$run/control.wav"; title=QA-control.wav; deadline=180;;
  *) echo "Unknown QA mode"; exit 2;;
esac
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
emulator -avd kotoba -no-window -no-audio -no-snapshot -no-boot-anim -partition-size 8192 \
  -memory 5120 -cores 2 -gpu swiftshader_indirect > "$run/kotoba-emulator.log" 2>&1 &
emu=$!
trap 'status=$?; if [ "$status" -ne 0 ]; then tail -35 "$run/kotoba-emulator.log"; timeout 5 adb logcat -d -s StudioRealKotoba:I AndroidRuntime:E libc:F DEBUG:F ActivityManager:I 2>/dev/null | tail -90 || true; fi; kill "$emu" 2>/dev/null || true' EXIT
timeout 300 adb wait-for-device
timeout 300 bash -c 'until adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
android_sdk=$(adb shell getprop ro.build.version.sdk | tr -d '\r')
android_abi=$(adb shell getprop ro.product.cpu.abi | tr -d '\r')
guest_mem=$(adb shell cat /proc/meminfo | tr -d '\r' | awk '/^MemAvailable:/ {print $2}')
guest_disk=$(adb shell df -k /data | tr -d '\r' | awk 'END {print $4}')
echo "Android api=$android_sdk ABI=$android_abi heap=$(adb shell getprop dalvik.vm.heapgrowthlimit) available-KiB=$guest_mem free-data-KiB=$guest_disk"
[[ "$android_sdk" == 35 && "$android_abi" == x86_64 ]]
(( guest_mem >= 2359296 && guest_disk >= 3145728 ))
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
app=com.studiosubtitle
folder=/sdcard/Download/StudioProjectQa
adb shell mkdir -p "$folder"
adb push "$source" "$folder/$title"
printf 'This is deliberately not a model.\n' > "$run/invalid-model"
adb push "$run/invalid-model" "$folder/Probe.bin"
scenario() {
  local method=$1 marker=$2
  adb shell am force-stop "$app"
  if adb shell pidof "$app" | grep -q '[0-9]'; then echo 'Force-stop not witnessed'; return 1; fi
  adb logcat -c
  timeout "$deadline" adb shell am instrument -w -e realKotoba "$mode" -e class "com.studiosubtitle.RealKotobaOfflineJourneyTest#$method" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$run/$method.log"
  adb logcat -d -s StudioRealKotoba:I | tee "$run/$method.device"
  grep -Eq '^OK \(1 test\)' "$run/$method.log"
  grep -Fq "$marker" "$run/$method.device"
}
scenario selectKotobaAndImportTheLicensedSpeechThroughFiles 'PASS ordinary Kotoba Q5 preset'
scenario rejectInvalidBackupBeforeWeightTransfer 'PASS exact backup picker rejected'
if [[ "$mode" == control-no-weights ]]; then
  adb push "$run/vad-control.gguf" "$folder/FireRed-backup.gguf"
  scenario restoreActualDetector 'PASS restored catalog pin firered-vad.gguf'
  adb push "$run/kotoba-control.bin" "$folder/Kotoba-backup.bin"
  scenario restoreActualKotoba 'PASS restored catalog pin ggml-kotoba-whisper-v2.0-q5_0.bin'
  scenario ordinaryTranscribeRunsTheRealDetectorAndWhisper 'PASS weight-free controlled decoder'
  grep -Fq 'PASS diagnosed active controlled worker early' "$run/ordinaryTranscribeRunsTheRealDetectorAndWhisper.device"
  scenario coldReopenAndExportBothRealFiles 'PASS cold reopen, byte-identical raw'
  adb exec-out cat "$folder/$title" | cmp - "$source"
  echo 'Six intentionally weight-free Android controls. No real recognition or translation was tested.'
  exit 0
fi
touch "$run/kotoba-guest-ready"
await_pin() {
  local file=$1
  for ((n=0;n<350;n++)); do
    [[ ! -f "$run/$file" ]] || return 0
    [[ ! -f "$run/kotoba-download-failed" ]] || return 1
    sleep 1
  done
  return 1
}
await_pin vad-verified
timeout 60 adb push "$run/vad-verified" "$folder/FireRed-backup.gguf"
scenario restoreActualDetector 'PASS restored catalog pin firered-vad.gguf'
touch "$run/vad-installed"
await_pin kotoba-verified
timeout 200 adb push "$run/kotoba-verified" "$folder/Kotoba-backup.bin"
test "$(adb shell stat -c %s "$folder/Kotoba-backup.bin" | tr -d '\r')" = 537819875
scenario restoreActualKotoba 'PASS restored catalog pin ggml-kotoba-whisper-v2.0-q5_0.bin'
scenario ordinaryTranscribeRunsTheRealDetectorAndWhisper 'PASS production FireRed and Kotoba decode'
scenario coldReopenAndExportBothRealFiles 'PASS cold reopen, byte-identical raw'
adb exec-out cat "$folder/$title" | cmp - "$source"
echo '6/6 executed Android markers. Input picker document byte-identical. No non-loopback network path to offload inference.'
