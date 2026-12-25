#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)";qa="$root/tools/classic-fidelity-decoder-qa"
work="$(mkdir -p "$1";cd "$1";pwd)";cd "$work";test "$(uname -m)" = aarch64
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 NUMBA_NUM_THREADS=1 PYTHONDONTWRITEBYTECODE=1
fetch(){ curl -fLsS --retry 3 --connect-timeout 15 --max-time 180 "$1" -o "$2"; }
git init -q whisper;git -C whisper fetch --quiet --depth=1 https://github.com/openai/whisper.git 5f86d1d86363843179951550570367b37c5d6f78;git -C whisper checkout --detach FETCH_HEAD
test "$(git -C whisper rev-parse HEAD)" = 5f86d1d86363843179951550570367b37c5d6f78
sha=65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9
curl -fLsS --retry 3 --connect-timeout 15 --max-time 200 --max-filesize 75572083 "https://openaipublic.azureedge.net/main/whisper/models/$sha/tiny.pt" -o tiny.pt
fetch https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32 neutral-ja.f32
python3.12 -m venv venv;venv/bin/pip install --disable-pip-version-check --only-binary=:all: --index-url https://download.pytorch.org/whl/cpu 'torch==2.11.0+cpu';venv/bin/pip install --disable-pip-version-check --only-binary=:all: 'numpy==2.5.5' 'tiktoken==0.14.0' 'numba==0.68.1' 'more-itertools==11.2.1' 'tqdm==4.70.2'
venv/bin/python "$qa/score_boundary_reference.py" "$work/whisper" "$work/neutral-ja.f32" "$work/tiny.pt" "$work/rank" "${2:-}"
bash "$qa/fetch-jars.sh" "$work";lib="$work/compiler/kotlin-stdlib-2.0.21.jar:$work/ort-1.32.0.jar";src="$root/app/src/debug/java/com/studiosubtitle"
java -cp "$work/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$lib" "$src/StudioFidelityTinyDecoder.kt" "$src/StudioFidelityTinyPolicy.kt" "$src/StudioFidelityArmLogSoftmax.kt" "$src/StudioFidelityTinyBeam2.kt" "$qa/FidelityScoreBoundaryCli.kt" "$qa/FidelityArmScoreOracleCli.kt" -d "$work/beam.jar"
entry=FidelityScoreBoundaryCli; if [[ "${2:-}" == "--strict" ]]; then entry=FidelityArmScoreOracleCli; fi
java -Xmx650m -cp "$work/beam.jar:$lib" "com.studiosubtitle.$entry" "$work/rank"
