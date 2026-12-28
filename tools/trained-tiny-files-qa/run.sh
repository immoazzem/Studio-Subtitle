#!/usr/bin/env bash
set -euo pipefail
work=$RUNNER_TEMP/tiny-input; mkdir -p "$work"
image='system-images;android-35;google_apis;x86_64'
manager="$(find "$ANDROID_HOME/cmdline-tools" -type f -path '*/bin/sdkmanager' -print -quit)"
export PATH="$(dirname "$manager"):$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
"$manager" "emulator" "$image" >/dev/null
export ANDROID_AVD_HOME="$RUNNER_TEMP/tiny-avds"; mkdir -p "$ANDROID_AVD_HOME"
echo no | avdmanager create avd -n trained_tiny -k "$image" --path "$ANDROID_AVD_HOME/trained_tiny.avd" --force
printf '\nhw.ramSize=3072\nhw.cpu.ncore=2\ndisk.dataPartition.size=4G\n' >> "$ANDROID_AVD_HOME/trained_tiny.avd/config.ini"
launcher=("$ANDROID_HOME/emulator/emulator" -avd trained_tiny -cores 2 -no-window -no-audio -no-snapshot -no-boot-anim -partition-size 4096 -gpu swiftshader_indirect)
test -c /dev/kvm
if test -w /dev/kvm; then "${launcher[@]}" > "$RUNNER_TEMP/emulator.log" 2>&1 &
else sudo --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME,ANDROID_SDK_ROOT,HOME "${launcher[@]}" > "$RUNNER_TEMP/emulator.log" 2>&1 & fi
trap 'tail -20 "$RUNNER_TEMP/emulator.log" || true; timeout 8 adb logcat -d -s TrainedTinyQA:I StudioExportQA:I AndroidRuntime:E "*:S" | tail -55 || true' ERR
timeout 300 adb wait-for-device
timeout 300 bash -c 'until adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
test "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
echo "Android API 35 x86_64; heap $(adb shell getprop dalvik.vm.heapgrowthlimit); CPU $(adb shell cat /sys/devices/system/cpu/present)"
adb install app/build/outputs/apk/debug/app-debug.apk
adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
app=com.studiosubtitle; adb shell run-as "$app" mkdir -p files/trained-tiny
adb shell mkdir -p /sdcard/Download/StudioControlGate
test "$(df -Pk "$work" | awk 'END {print $4}')" -ge 500000
test "$(adb shell df -k /data | tr -d '\r' | awk 'END {print $4}')" -ge 450000
# Only one bounded public GET per asset (redirects permitted, retries disabled). Never cached/uploaded.
pin() {
  local url=$1 name=$2 length=$3 digest=$4
  curl --proto '=https' --proto-redir '=https' --fail --location --max-redirs 5 --silent --show-error \
    --max-time 180 --connect-timeout 20 --max-filesize "$length" "$url" -o "$work/$name" \
    --write-out 'public input HTTP %{http_code}, %{size_download} bytes\n'
  test "$(stat -c '%s' "$work/$name")" = "$length"; printf '%s  %s\n' "$digest" "$work/$name" | sha256sum -c -
}
pin 'https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32' neutral.f32 576000 826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd
base=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/crispasr
for src in engine lines; do curl -fsSL --max-time 45 --max-filesize 160000 "$base/$src.py" -o "$work/$src.py"; done
python3 tools/crisp-lines-qa/oracle.py "$work"
python3 - "$work" <<'PY'
import math,struct,sys,wave
from pathlib import Path
d=Path(sys.argv[1]);p=b"".join(struct.pack("<h",max(-32768,min(32767,math.floor(v*32768)))) for v, in struct.iter_unpack("<f",(d/"neutral.f32").read_bytes()))
assert len(p)==288000
(d/"neutral.pcm").write_bytes(p)
with wave.open(str(d/"neutral.wav"),"wb") as w:
    w.setparams((1,2,16000,0,"NONE","not compressed"));w.writeframes(p)
PY
model=ggml-tiny.bin; vad=firered-vad.gguf
pin "https://huggingface.co/cstr/firered-vad-GGUF/resolve/f965baa5daf11f6dbad5fd10068455666980c717/$vad?download=true&qa=$GITHUB_RUN_ID" "$vad" 2357952 72d37db1a5d2a9db386d1452b3f54d13f97bea79710105fc65acd050ea7db600
pin "https://huggingface.co/ggerganov/whisper.cpp/resolve/fb5ed9369c26eaf08392504d8446da431e0fffb9/$model?download=true&qa=$GITHUB_RUN_ID" "$model" 77691713 be07e048e1e599ad46341c8d2a135645097a538221678b7acdd1b1919c6e1b21
for n in neutral.wav "$model" "$vad"; do
  adb shell -T "run-as $app sh -c 'cat > files/trained-tiny/$n'" < "$work/$n"
done
# Only the three verified input files above enter Android. The reference runs separately: no host hint is given to the app.
adb logcat -c
timeout 600 adb shell am instrument -w -e class com.studiosubtitle.TrainedTinyFilesTest#ordinarySavedAudioUsesRealWeightsAndPublishesBothFiles "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee "$work/device.log"
adb logcat -d -s TrainedTinyQA:I StudioExportQA:I AndroidRuntime:E '*:S' | tee "$work/readbacks.log"
grep -Eq '^OK \(1 test\)' "$work/device.log"
test "$(grep -Fc 'CONTROL-EXPORT READBACK ' "$work/readbacks.log")" = 2
grep -F 'FILES COMPLETE: two distinct provider documents re-read' "$work/readbacks.log"
adb exec-out "cat '/sdcard/Download/StudioControlGate/Fleurs Tiny.ja.srt'" > "$work/provider.edited.srt"
adb exec-out "cat '/sdcard/Download/StudioControlGate/Fleurs Tiny.raw.ja.srt'" > "$work/provider.raw.srt"
test -s "$work/provider.edited.srt"; test -s "$work/provider.raw.srt"
# No Android packet or subtitle is consumed by the Linux reference decoder.
timeout 300 "$(cat "$RUNNER_TEMP/tiny-oracle-path")" "$work/neutral.pcm" "$work/$vad" "$work/$model" "$work/reference.tsv"
python3 tools/trained-tiny-files-qa/compare.py "$work"
