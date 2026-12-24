#!/usr/bin/env bash
# Public standard host runner only; no large model downloads or user media.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
work="$(mkdir -p "$1"; cd "$1"; pwd)"
qa="$root/tools/classic-fast-timing-qa"
old="$root/tools/classic-faster-qa"
fetch(){ curl -fLsS --retry 3 --connect-timeout 15 --max-time 180 "$1" -o "$2"; }
cd "$work"
st=https://raw.githubusercontent.com/meizhong986/stable-ts-fix-setup/db1358dcc5f4ef7b252a64cdfa7f885e4d60d999/stable_whisper
fw=https://raw.githubusercontent.com/SYSTRAN/faster-whisper/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper
sv=https://raw.githubusercontent.com/snakers4/silero-vad/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/src/silero_vad
up=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav
fetch "$st/result.py" result.py
fetch "$st/stabilization/__init__.py" stabilization.py
fetch "$st/stabilization/utils.py" utils.py
fetch "$st/default.py" default.py
fetch "$st/utils.py" stable_root_utils.py
fetch "$fw/transcribe.py" transcribe.py
fetch "$fw/vad.py" vad.py
fetch "$up/modules/srt_stitching.py" srt_stitching.py
fetch "$fw/assets/silero_vad_v6.onnx" silero-v6.onnx
fetch "$sv/data/silero_vad.onnx" stable-silero.onnx
fetch 'https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32' neutral-ja.f32
python3.12 -m venv venv
venv/bin/pip install --disable-pip-version-check 'numpy==2.3.5' 'onnxruntime==1.32.0' 'srt==3.5.3'
export PYTHONPATH="$old"
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
venv/bin/python "$qa/generate_fast_timing_oracle.py" . srt_stitching.py .
for f in fast-profile-timing fast-historical-stitch; do
    gzip -dc "$f.tsv.gz" > "$f.tsv"; gzip -dc "$root/app/src/test/resources/$f.tsv.gz" | cmp - "$f.tsv"
done
echo PINNED_UPSTREAM_FAST_TIMING_AND_STITCH_FIXTURES_EXACT
# Reuse the existing checksum-pinned compiler/ORT host toolchain script.
bash "$old/compile-stable-tools.sh" "$root" "$work"
src="$root/app/src/main/java/com/studiosubtitle"
test="$root/app/src/test/java/com/studiosubtitle"
cp="$work/stable-tools.jar:$work/ort-1.32.0.jar:$work/compiler/kotlin-stdlib-2.0.21.jar:$work/compiler/junit-4.13.2.jar:$work/compiler/hamcrest-core-1.3.jar"
files=(StudioClassicFastPlan.kt StudioSemanticScenes.kt StudioSemanticFeatures.kt StudioSemanticWard.kt StudioSemanticSilence.kt WardTileCache.kt
       StudioClassicFastTiming.kt StudioFastQaHistory.kt StudioFasterQaHistory.kt)
paths=(); for f in "${files[@]}"; do paths+=("$src/$f"); done
java -cp "$work/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 \
    -Xfriend-paths="$work/stable-tools.jar" -classpath "$cp" "${paths[@]}" "$qa/FastTimingRealCli.kt" \
    "$test/StudioClassicFastTimingHistoryTest.kt" "$test/StudioClassicFastTimingOracleTest.kt" -d "$work/fast-timing-tools.jar"
cp="$root/app/src/test/resources:$work/fast-timing-tools.jar:$cp"
java -cp "$cp" org.junit.runner.JUnitCore com.studiosubtitle.StudioClassicFastTimingHistoryTest com.studiosubtitle.StudioClassicFastTimingOracleTest
venv/bin/python "$qa/compare_scene_silence.py" "$work" "$cp"
