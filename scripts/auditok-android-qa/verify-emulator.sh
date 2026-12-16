#!/usr/bin/env bash
set -euo pipefail
qa=$(cd "$(dirname "$0")" && pwd)
out="${1:-auditok-emulator-results}"; mkdir -p "$out"
python3 "$qa/generate-fixtures.py"
model="$out/whisperseg-ja-asmr.onnx"
curl -fL --retry 3 -o "$model" 'https://huggingface.co/TransWithAI/Whisper-Vad-EncDec-ASMR-onnx/resolve/6ac29e2cbf2f4f8e9b639861766a8639dd666e9c/model.onnx'
test "$(wc -c < "$model")" -eq 119137398
echo "cd47513515766d57f740e3094440dbbca9ab87e026b9cf21540d7ad588c0e047  $model" | sha256sum -c
echo "719a57af834732e2cb04ec175323a45970b2960fb948c5d15fb6a72a7e4a8bf5  $qa/chapters.wav" | sha256sum -c
echo "6fb9556a427fd29fba37576b494188d7593e672d6138d79124aeef2aaf020347  $qa/fine-synthetic.wav" | sha256sum -c
pkg=com.studiosubtitle
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell run-as "$pkg" mkdir -p files
for file in "$model" "$qa/chapters.wav" "$qa/fine-synthetic.wav"; do
    name=${file##*/}
    adb push "$file" "/data/local/tmp/$name"
    adb shell "run-as $pkg cp /data/local/tmp/$name files/$name"
    adb shell rm "/data/local/tmp/$name"
done
rm "$model"
timeout 300 adb shell am instrument -w -r "$pkg/.StudioAuditokAndroidSmoke" | tee "$out/instrumentation.log"
grep -Fq 'PASS: Auditok' "$out/instrumentation.log"
grep -Fq 'INSTRUMENTATION_CODE: -1' "$out/instrumentation.log"
