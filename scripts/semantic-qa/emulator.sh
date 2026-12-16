#!/usr/bin/env bash
set -euo pipefail
serial=emulator-5554
pkg=com.studiosubtitle
adb=(adb -s "$serial")
[[ "$ANDROID_SERIAL" == "$serial" && "${GITHUB_ACTIONS:-}" == "true" ]]
[[ "$("${adb[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$("${adb[@]}" shell getprop ro.build.version.sdk | tr -d '\r')" == 35 ]]
tmp="$(mktemp -d)"
trap 'rm -rf -- "$tmp"' EXIT
curl -fsSL --retry 2 --max-time 180 'https://huggingface.co/TransWithAI/Whisper-Vad-EncDec-ASMR-onnx/resolve/6ac29e2cbf2f4f8e9b639861766a8639dd666e9c/model.onnx' -o "$tmp/whisperseg-ja-asmr.onnx"
curl -fsSL --retry 2 --max-time 60 'https://huggingface.co/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/test_wavs/ja.wav' -o "$tmp/ja-fixture.wav"
(cd "$tmp"; printf '%s\n' 'cd47513515766d57f740e3094440dbbca9ab87e026b9cf21540d7ad588c0e047  whisperseg-ja-asmr.onnx' '460bd8dccb0d2a5f4e29c628f837be4082d13defc64c3fc21dd1b6bb0e119095  ja-fixture.wav' | sha256sum -c -)
"${adb[@]}" install -r app/build/outputs/apk/debug/app-debug.apk
"${adb[@]}" shell run-as "$pkg" mkdir -p files
for f in whisperseg-ja-asmr.onnx ja-fixture.wav; do
  "${adb[@]}" push "$tmp/$f" "/data/local/tmp/studio-$f"
  "${adb[@]}" shell run-as "$pkg" cp "/data/local/tmp/studio-$f" "files/$f"
done
"${adb[@]}" shell svc wifi disable
"${adb[@]}" shell svc data disable
timeout 150 "${adb[@]}" shell am instrument -w -r "$pkg/.StudioSemanticAndroidSmoke" | tee semantic-emulator-results/detector.log
grep -Fq 'PASS: Semantic ranges ran through the real WhisperSeg Android runtime' semantic-emulator-results/detector.log
grep -Fq 'INSTRUMENTATION_CODE: -1' semantic-emulator-results/detector.log
