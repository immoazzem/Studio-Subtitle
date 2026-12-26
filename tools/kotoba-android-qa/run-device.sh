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
# Optional non-fatal snapshots of the *already running* debuggable test process, only on
# the real-model trial. Do not change guest settings, root adb, send a crash signal,
# retry inference, or lengthen the 480 s in-app gate. Only native frames from Studio's
# packaged JNI and symbol names from the local build are printed; no dumps are uploaded.
observe_kotoba() {
  local pid phase idx offset symbolizer shown
  symbolizer=$(find "$ANDROID_HOME/ndk" -path '*/prebuilt/linux-x86_64/bin/llvm-addr2line' -print -quit)
  for idx in 1 2; do
    if ((idx==1)); then sleep 65; else sleep 210; fi
    pid=$(adb shell pidof com.studiosubtitle | tr -d '\r')
    [[ "$pid" =~ ^[0-9]+$ ]] || return 0
    phase=$(adb logcat -d -s StudioRealKotoba:I '*:S' | awk '/SAMPLE / {last=$0} END {print last}')
    [[ "$phase" == *'running=true'* ]] || return 0
    echo "OBSERVE-$idx $phase"
    # Three seconds at 37 Hz, application-only, non-root. A policy denial is recorded
    # as unavailable, never 'fixed' by relaxing any Android or host protection.
    if timeout 12 adb shell simpleperf record --app com.studiosubtitle -p "$pid" \
         -e task-clock:u -f 37 --duration 3 -o /data/local/tmp/studio-kotoba-perf.data \
         > "$run/kotoba-perf-$idx.log" 2>&1; then
      if timeout 8 adb shell simpleperf report -i /data/local/tmp/studio-kotoba-perf.data \
           --sort dso,symbol -n > "$run/kotoba-summary-$idx.log" 2>&1; then
        echo "CPU-PROFILE-$idx (3 s; 37 Hz):"
        sed -n '1,21p' "$run/kotoba-summary-$idx.log"
      fi
    else
      echo "CPU-PROFILE-$idx unavailable under unchanged guest policy:"
      tail -4 "$run/kotoba-perf-$idx.log"
    fi
    # -b requests a nonfatal backtrace, not a tombstone/kill. At most two short
    # snapshots; these can briefly pause the test process. Percentages are not
    # inferred from frame counts. Native Release code is unchanged for this trial.
    if timeout 12 adb shell debuggerd -b "$pid" > "$run/kotoba-stack-$idx.log" 2>&1; then
      shown=0
      while IFS= read -r offset; do
        [[ "$offset" =~ ^[[:xdigit:]]+$ ]] || continue
        shown=$((shown+1))
        if [[ -x "$symbolizer" && -f "$run/real-jni/libstudiosubtitle_jni.so" ]]; then
          printf 'JNI-PC-%s 0x%s ' "$idx" "$offset"
          "$symbolizer" -Cf -e "$run/real-jni/libstudiosubtitle_jni.so" "0x$offset" | sed -n '1p'
        else
          echo "JNI-PC-$idx 0x$offset (symbolizer unavailable)"
        fi
      done < <(awk '/^[[:space:]]*#[0-9]+[[:space:]]+pc[[:space:]]+[0-9a-f]+[[:space:]].*libstudiosubtitle_jni\.so/ {print $3}' "$run/kotoba-stack-$idx.log" | sort -u | sed -n '1,32p')
      echo "NATIVE-STACK-$idx unique Studio JNI frame offsets: $shown"
    else
      echo "NATIVE-STACK-$idx unavailable under unchanged guest policy."
    fi
  done
}
scenario() {
  local method=$1 marker=$2 class=RealKotobaOfflineJourneyTest
  if [[ "$method" == restoreActualKotoba ]]; then class=SystemClockKotobaRestoreTest; fi
  adb shell am force-stop "$app"
  if adb shell pidof "$app" | grep -q '[0-9]'; then echo 'Force-stop not witnessed'; return 1; fi
  adb logcat -c
  local observer=""
  if [[ "$mode" == pinned-offline && "$method" == ordinaryTranscribeRunsTheRealDetectorAndWhisper ]]; then
    observe_kotoba & observer=$!
  fi
  timeout "$deadline" adb shell am instrument -w -e realKotoba "$mode" -e class "com.studiosubtitle.$class#$method" "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$run/$method.log"
  if [[ -n "$observer" ]]; then kill "$observer" 2>/dev/null || true; wait "$observer" 2>/dev/null || true; fi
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
