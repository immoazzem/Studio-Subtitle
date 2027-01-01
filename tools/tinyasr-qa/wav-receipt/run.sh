#!/usr/bin/env bash
set -euo pipefail
root="$(pwd)"
h="$root/tools/tinyasr-qa/wav-receipt"
product="$root/app/src/main/java/com/studiosubtitle"
out="$1"; test ! -e "$out"; mkdir "$out"
original=aeb4a2a82d91b3703725da7d6becbb2543ece5bf
actual="$(git hash-object "$product/StudioAutomaticAudio.kt")"
test "$(git hash-object "$product/StudioJobs.kt")" = 981d584bb4baab0a1a7aa322acada1ff0bbbea7b
mode=corrected
if [[ "$actual" == "$original" ]]; then mode=original; fi
printf 'Source helper=%s action=%s mode=%s\n' "$actual" "$(git hash-object "$product/StudioJobs.kt")" "$mode"
python3 -B "$h/entry.py" "$product/StudioJobs.kt" "$product/MainActivity.kt" "$out/Action.kt"
kotlinc -jvm-target 17 "$h"/*.kt "$out/Action.kt" "$product/StudioAutomaticAudio.kt" -include-runtime -d "$out/probe.jar"
java -jar "$out/probe.jar" "$mode" "$out/fixtures" | tee "$out/result.txt"
if [[ "$mode" == original ]]; then
    grep -Fx 'RESULT mode=original cases=11 falseDeletionReports=3 duplicatePublications=3 allSentinelsIntact=true' "$out/result.txt"
else
    grep -Fx 'RESULT mode=corrected cases=11 falseDeletionReports=0 duplicatePublications=0 allSentinelsIntact=true' "$out/result.txt"
fi
