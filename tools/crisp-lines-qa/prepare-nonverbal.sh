#!/usr/bin/env bash
set -euo pipefail
d=$1
base=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav
# Small, immutable reference sources/data only. No mutable gist, model weights or Python installer.
while read -r path blob; do
  name=${path##*/}
  curl -fsSL --retry 2 "$base/$path" -o "$d/$name"
  test "$(git hash-object "$d/$name")" = "$blob"
done <<'PINS'
modules/subs_sanitization_gate.py 784b5953803300bee13e5befc315b4c5e79cf25d
modules/subtitle_pipeline/cleaners/nonverbal_line_filter.py 738983297ab124266dffe36b7b5576e49649872b
modules/subtitle_pipeline/cleaners/nonlinguistic_utterance_filter.py 55188b46075a4426ffb06b2f712e0847e42ef9aa
modules/subtitle_pipeline/cleaners/scene_overlap_resolver.py f4b500716a51b07176814348665311501dd29814
modules/hallucination_remover.py aa83ceab9598367f053a832cc1a237b9b62e7380
data/hallucination_filters/filter_list_v08.json 534abc40747c5e55dace1a387a8fcf73803b6c74
data/hallucination_filters/regexp_v09.json 96bd56d6478621154bcc4a73343d4e24de3a56e3
PINS
bash tools/crisp-lines-qa/prepare-repetition.sh "$d" --nonverbal
