#!/usr/bin/env bash
# Reuse the exact small official FireRed scientific environment and its verified
# real output, already provisioned by the previous step. No large ASR download.
set -euo pipefail
test "$(uname -m)" = aarch64
source="$(cd "$(dirname "$0")/../.." && pwd)"
work="$(cd "$1" && pwd)"
qa="$source/tools/classic-fidelity-logmel-qa"
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 PYTHONDONTWRITEBYTECODE=1
export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
mkdir -p "$work/openai-ref/assets"
base=https://raw.githubusercontent.com/openai/whisper/5f86d1d86363843179951550570367b37c5d6f78/whisper
for f in audio.py utils.py transcribe.py assets/mel_filters.npz; do
  curl -fsSL --retry 3 --max-time 90 "$base/$f" -o "$work/openai-ref/$f"
done
"$work/venv/bin/python" "$qa/generate_filters.py" "$work/openai-ref/assets/mel_filters.npz" | cmp - "$source/app/src/main/cpp/fidelity_logmel/mel80_weights.inc"
"$work/venv/bin/python" "$qa/reference.py" "$work/openai-ref" "$work/neutral-ja.f32" "$work/openai-mel-reference" "$work/real"
cmake -S "$source/app/src/main/cpp/fidelity_logmel" -B "$work/native-logmel" -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build "$work/native-logmel" --parallel 2
native="$work/native-logmel/libstudiosubtitle_fidelity_mel.so"
readelf -lW "$native" | awk '/^[[:space:]]*LOAD / {n++; if ($NF!="0x4000") bad=1} END {exit !(n&&!bad)}'
test "$(nm -D --defined-only "$native" | awk '{print $NF}')" = Java_com_studiosubtitle_StudioFidelityOpenAiMel_nativePaddedMel
cp="$work/fidelity-host.jar:$work/compiler/kotlin-stdlib-2.0.21.jar:$work/compiler/junit-4.13.2.jar:$work/compiler/hamcrest-core-1.3.jar:$work/ort-1.32.0.jar"
java -cp "$work/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$cp" "-Xfriend-paths=$work/fidelity-host.jar" \
    "$source/app/src/main/java/com/studiosubtitle/StudioFidelityOpenAiMel.kt" "$source/app/src/test/java/com/studiosubtitle/StudioFidelityOpenAiMelTest.kt" "$qa/FidelityOpenAiMelCli.kt" -d "$work/mel-host.jar"
java -cp "$work/mel-host.jar:$cp" org.junit.runner.JUnitCore com.studiosubtitle.StudioFidelityOpenAiMelTest
/usr/bin/time -v timeout 300s java -Xmx768m -Djava.library.path="$work/native-fbank:$work/native-logmel" -cp "$work/mel-host.jar:$cp" com.studiosubtitle.FidelityOpenAiMelCli "$work/openai-mel-reference" "$work/real" "$work/real/firered-offline.onnx" "$work/model/cmvn.ark"
