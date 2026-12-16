#!/usr/bin/env bash
set -euo pipefail
qa=$(cd "$(dirname "$0")" && pwd)
out="${1:-timing-emulator-results}"
mkdir -p "$out"
apk=app/build/outputs/apk/debug/app-debug.apk
model="$out/ggml-small.bin"
curl -fL --retry 3 -o "$model" 'https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.bin'
test "$(wc -c < "$model")" -eq 487601967
echo "1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b  $model" | sha256sum -c
echo "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  $qa/neutral-ja.f32" | sha256sum -c
align="$out/wav2vec2-large-xlsr-53-japanese-q4_k.gguf"
curl -fL --retry 3 -o "$align" 'https://huggingface.co/cstr/wav2vec2-large-xlsr-53-japanese-GGUF/resolve/16c3b21fe7858426806f4bf795578497e0b5dad2/wav2vec2-large-xlsr-53-japanese-q4_k.gguf'
test "$(wc -c < "$align")" -eq 231505920
echo "080cf27f2ab700a296ceb9bccd61275ec29424a7eb9a80009f3dd0b10d52f29b  $align" | sha256sum -c
pkg=com.studiosubtitle
adb install -r "$apk"
adb shell run-as "$pkg" mkdir -p files
for file in "$model" "$align" "$qa/neutral-ja.f32"; do
    name=${file##*/}
    adb push "$file" "/data/local/tmp/$name"
    adb shell "run-as $pkg cp /data/local/tmp/$name files/$name"
    adb shell rm "/data/local/tmp/$name"
done
rm "$model" "$align"
timeout 300 adb shell am instrument -w -r "$pkg/.StudioCombinedTimingSmoke" | tee "$out/instrumentation.log"
grep -Fq 'PASS: real Android combined timing' "$out/instrumentation.log"
grep -Fq 'INSTRUMENTATION_CODE: -1' "$out/instrumentation.log"
