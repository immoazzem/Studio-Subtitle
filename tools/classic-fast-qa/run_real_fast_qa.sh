#!/usr/bin/env bash
# Ordinary public host QA, no ASR model download or private media.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
work="${1:?temporary QA workspace}"
mkdir -p "$work/upstream" "$work/compiler"
fetch(){ curl -fsSL --retry 2 --max-time 180 "$1" -o "$2"; }
pin='https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c'
fetch "$pin/whisperjav/config/components/features/scene_detection.py" "$work/upstream/scene_detection.py"
fetch "$pin/whisperjav/config/components/asr/stable_ts.py" "$work/upstream/stable_ts.py"
fetch "$pin/whisperjav/config/legacy.py" "$work/upstream/legacy.py"
fetch "$pin/whisperjav/vendor/semantic_audio_clustering.py" "$work/upstream/semantic_audio_clustering.py"
fetch "$pin/whisperjav/config/segmenter_presets.py" "$work/upstream/segmenter_presets.py"
fetch "$pin/whisperjav/main.py" "$work/upstream/main.py"
fetch "$pin/whisperjav/pipelines/fast_pipeline.py" "$work/upstream/fast_pipeline.py"
fetch "$pin/whisperjav/modules/scene_detection_backends/semantic_adapter.py" "$work/upstream/semantic_adapter.py"
fetch "$pin/whisperjav/modules/stable_ts_asr.py" "$work/upstream/stable_ts_asr.py"
fw='https://raw.githubusercontent.com/SYSTRAN/faster-whisper/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper'
fetch "$fw/vad.py" "$work/pinned-vad.py"
fetch "$fw/assets/silero_vad_v6.onnx" "$work/silero-v6.onnx"
fetch 'https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32' "$work/neutral-ja.f32"
echo "914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9  $work/silero-v6.onnx" | sha256sum -c -
echo "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  $work/neutral-ja.f32" | sha256sum -c -
python3 -m venv "$work/venv"
"$work/venv/bin/python" -m pip install --disable-pip-version-check 'numpy==2.3.5' 'scipy==1.17.0' 'scikit-learn==1.8.0' 'pydantic==2.13.4' 'librosa==0.11.0' 'soundfile==0.13.1' 'numba==0.68.1' 'onnxruntime==1.32.0'
qa="$root/tools/classic-fast-qa"
"$work/venv/bin/python" "$qa/generate_fast_oracle.py" "$work/upstream" "$work/pinned-vad.py" "$work/fast-scene-and-decoder.tsv"
cmp "$work/fast-scene-and-decoder.tsv" "$root/app/src/test/resources/fast-scene-and-decoder.tsv"
echo "EXACT PINNED FAST PROFILE / SCENE / DECODER FIXTURE"
OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 "$work/venv/bin/python" "$qa/real_fast_reference.py" "$work/upstream" "$work/pinned-vad.py" "$work/silero-v6.onnx" "$work/neutral-ja.f32" "$work/inputs"
mvn='https://repo.maven.apache.org/maven2'
fetch "$mvn/org/jetbrains/kotlin/kotlin-compiler-embeddable/2.0.21/kotlin-compiler-embeddable-2.0.21.jar" "$work/compiler/kotlin-compiler-embeddable-2.0.21.jar"
echo "9fa8cdd1de0dccffe154c997d423ec6b5f53cd6d9177e3a77a9b0de03fb1bc81  $work/compiler/kotlin-compiler-embeddable-2.0.21.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/kotlin/kotlin-daemon-embeddable/2.0.21/kotlin-daemon-embeddable-2.0.21.jar" "$work/compiler/kotlin-daemon-embeddable-2.0.21.jar"
echo "b1a0a73c5022f8dd05a638c6b76b2bd7361818a1f3860ff2644133b1dd2bdb03  $work/compiler/kotlin-daemon-embeddable-2.0.21.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/kotlin/kotlin-reflect/1.6.10/kotlin-reflect-1.6.10.jar" "$work/compiler/kotlin-reflect-1.6.10.jar"
echo "3277ac102ae17aad10a55abec75ff5696c8d109790396434b496e75087854203  $work/compiler/kotlin-reflect-1.6.10.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/kotlin/kotlin-script-runtime/2.0.21/kotlin-script-runtime-2.0.21.jar" "$work/compiler/kotlin-script-runtime-2.0.21.jar"
echo "9c111f8d08ade455566272d561921adc2b2cb6b7a4ccee38d9829c5e3a1ca6a3  $work/compiler/kotlin-script-runtime-2.0.21.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar" "$work/compiler/kotlin-stdlib-2.0.21.jar"
echo "f31cc53f105a7e48c093683bbd5437561d1233920513774b470805641bedbc09  $work/compiler/kotlin-stdlib-2.0.21.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.6.4/kotlinx-coroutines-core-jvm-1.6.4.jar" "$work/compiler/kotlinx-coroutines-core-jvm-1.6.4.jar"
echo "c24c8bb27bb320c4a93871501a7e5e0c61607638907b197aef675513d4c820be  $work/compiler/kotlinx-coroutines-core-jvm-1.6.4.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar" "$work/compiler/trove4j-1.0.20200330.jar"
echo "c5fd725bffab51846bf3c77db1383c60aaaebfe1b7fe2f00d23fe1b7df0a439d  $work/compiler/trove4j-1.0.20200330.jar" | sha256sum -c -
fetch "$mvn/org/jetbrains/annotations/13.0/annotations-13.0.jar" "$work/compiler/annotations-13.0.jar"
echo "ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478  $work/compiler/annotations-13.0.jar" | sha256sum -c -
fetch "$mvn/com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar" "$work/compiler/onnxruntime-1.32.0.jar"
echo "5f14563a52ac9dd5166c18b18ce837fd7589d4834e76e4e552c7b053d4b0538c  $work/compiler/onnxruntime-1.32.0.jar" | sha256sum -c -
src="$root/app/src/main/java/com/studiosubtitle"
cp="$work/compiler/kotlin-stdlib-2.0.21.jar:$work/compiler/onnxruntime-1.32.0.jar"
files=("$src/StudioClassicFastPlan.kt" "$src/StudioSemanticScenes.kt" "$src/StudioSemanticFeatures.kt" "$src/StudioSemanticWard.kt" "$src/StudioSemanticSilence.kt" "$src/WardTileCache.kt" "$src/StudioSileroV6Spans.kt" "$src/StudioSileroV6Ort.kt" "$src/StudioClassicFasterPlan.kt" "$src/StudioSileroV6Frames.kt" "$src/StudioClassicFasterNative.kt" "$src/StudioClassicFasterPacket.kt" "$src/StudioClassicFasterWordTiming.kt" "$src/StudioClassicBalancedWords.kt" "$src/StudioClassicBalancedAlignment.kt" "$src/StudioClassicCommittedAlignment.kt" "$src/StudioClassicLongTrial.kt" "$src/StudioClassicSeek.kt" "$src/StudioClassicSpeechMap.kt" "$src/StudioClassicBalancedPunctuation.kt" "$src/StudioClassicBalancedDuration.kt" "$src/StudioClassicBalancedSmoothing.kt" "$src/StudioClassicBalancedAllocation.kt" "$src/StudioClassicBundleContract.kt" "$src/StudioClassicCacheLease.kt" "$src/StudioClassicCt2.kt" "$src/Subtitle.kt")
java -cp "$work/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$cp" "${files[@]}" "$qa/FastRealQaCli.kt" -d "$work/fast-host.jar"
for case in balanced-single aggressive-repeated conservative-long aggressive-long-silence; do
  java -Xmx2g -cp "$work/fast-host.jar:$cp" com.studiosubtitle.FastRealQaCli "$work/silero-v6.onnx" "$work/inputs/$case/source.f32" "${case%%-*}" > "$work/inputs/$case/actual.tsv"
  diff -u "$work/inputs/$case/expected.tsv" "$work/inputs/$case/actual.tsv"
  echo "EXACT FAST ACTUAL SEMANTIC + ONNX INPUT: $case"
  cat "$work/inputs/$case/actual.tsv"
done
test "$(wc -l < "$work/inputs/aggressive-long-silence/actual.tsv")" -eq 3
echo ALL_REAL_FAST_CASES_EXACT
