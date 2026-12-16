#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
tools_dir="$(realpath "$here/../..")"
up="$(realpath "${1:?exact upstream checkout}")"
out="$(realpath -m "${2:?fresh fixture output}")"
[[ ! -e "$out" ]]
test "$(git -C "$up" rev-parse HEAD)" = 18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c
mods="$up/whisperjav/modules"
mkdir -p "$out/src"
export PYTHONPATH="$up${PYTHONPATH:+:$PYTHONPATH}"
python3 "$here/full_compose_oracle.py" --emit "$out"
python3 "$here/../file-gate/oracle.py" "$mods/subtitle_pipeline/cleaners/nonlinguistic_utterance_filter.py" \
    "$mods/subs_sanitization_gate.py" "$out/src"
cp "$here/"{Composer.kt,FullProbe.kt} "$out/src/"
cp "$here/../file-gate/Gate.kt" "$out/src/"
cp "$here/../hallucination/ClassicHallucination.kt" "$out/src/"
cp "$tools_dir/classic-cleanup-repetition-tail-qa/RepetitionTail.kt" "$out/src/"
cp "$tools_dir/classic-cleanup-curated-repetition-qa/CuratedRepetition.kt" "$out/src/"
sed 's/^fun main()/fun cpsStageStandaloneMain()/' "$tools_dir/classic-cleanup-cps-qa/ClassicCpsStage.kt" > "$out/src/Cps.kt"
sed 's/^fun main()/fun timingStageStandaloneMain()/' "$tools_dir/classic-cleanup-timing-qa/Timing.kt" > "$out/src/Timing.kt"
test "$(find "$out/src" -name '*.kt' -type f | wc -l)" -eq 9
test "$(wc -l < "$out/expected.txt")" -eq 4751
