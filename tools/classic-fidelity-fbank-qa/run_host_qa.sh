#!/usr/bin/env bash
# Standard public ARM64 only. Official small offline FireRed assets only;
# never fetch the distinct large OpenAI Whisper recognition checkpoint.
set -euo pipefail
source="$(cd "$(dirname "$0")/../.." && pwd)"
work="$(mkdir -p "$1"; cd "$1"; pwd)"
qa="$source/tools/classic-fidelity-qa"
frontend="$source/tools/classic-fidelity-fbank-qa"
export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
cd "$work"
test "$(uname -m)" = aarch64
mkdir -p pinned model package
fetch(){ curl -LfsS --retry 3 --connect-timeout 20 --max-time 180 "$1" -o "$2"; }
pin=https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav
fetch "$pin/modules/speech_segmentation/backends/firered_vad.py" pinned/firered_backend.py
fetch "$pin/modules/speech_segmentation/backends/ten.py" pinned/ten.py
fetch "$pin/modules/speech_segmentation/base.py" pinned/base.py
fetch "$pin/modules/whisper_pro_asr.py" pinned/whisper_pro.py
fetch "$pin/config/v4/ecosystems/tools/firered-vad-speech-segmentation.yaml" pinned/firered_tool.yaml
fetch "$pin/config/legacy.py" pinned/legacy.py
fetch "$pin/config/components/asr/openai_whisper.py" pinned/openai_options.py
fetch "$pin/config/segmenter_presets.py" pinned/segmenter_presets.py
fetch "$pin/vendor/semantic_audio_clustering.py" pinned/semantic_audio_clustering.py
fetch "$pin/modules/scene_detection_backends/semantic_adapter.py" pinned/semantic_adapter.py
hf='https://huggingface.co/FireRedTeam/FireRedVAD/resolve/3ffcd1a5a7315fd049e1826736677b37a9ca6043/VAD'
fetch "$hf/model.pth.tar" model/model.pth.tar
fetch "$hf/cmvn.ark" model/cmvn.ark
echo '63f4fb1b00a6b8607c118dd48efc18d5e40d67d99b7bf9aa7a8d61540cf23d71  model/model.pth.tar' | sha256sum -c -
echo 'c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473  model/cmvn.ark' | sha256sum -c -
test "$(wc -c < model/model.pth.tar)" = 2368049
test "$(wc -c < model/cmvn.ark)" = 1311
fetch 'https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32' neutral-ja.f32
echo '826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  neutral-ja.f32' | sha256sum -c -
python3.12 -m venv venv
venv/bin/pip install --disable-pip-version-check --only-binary=:all: --index-url https://download.pytorch.org/whl/cpu 'torch==2.11.0+cpu'
venv/bin/pip download --disable-pip-version-check --no-deps --only-binary=:all: 'fireredvad==0.0.2' 'kaldi-native-fbank==1.22.3'
echo '7aca392e5d6ab22add80f5920561928bf2cd4adc7474b6d20952257941a11cf5  fireredvad-0.0.2-py3-none-any.whl' | sha256sum -c -
echo 'f5a44b4a83cf9bf13d3f77858928068b06d3ec2238c27ff2e39393fbf7749c9f  kaldi_native_fbank-1.22.3-cp312-cp312-manylinux2014_aarch64.manylinux_2_17_aarch64.whl' | sha256sum -c -
venv/bin/python -m zipfile -e fireredvad-0.0.2-py3-none-any.whl package
venv/bin/pip install --disable-pip-version-check 'numpy==2.5.2' './kaldi_native_fbank-1.22.3-cp312-cp312-manylinux2014_aarch64.manylinux_2_17_aarch64.whl' 'kaldiio==2.18.1' \
    'soundfile==0.12.1' 'textgrid==1.6.1' 'pydantic==2.13.4' 'pyyaml==6.0.3' 'onnx==1.20.1' 'onnxruntime==1.32.0' \
    'scipy==1.18.1' 'scikit-learn==1.9.0' 'librosa==1.0.0' 'numba==0.67.0'
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1
venv/bin/python "$qa/generate_fidelity_oracle.py" "$work/pinned" "$work/package" "$work/regenerated.tsv.gz"
gzip -dc "$work/regenerated.tsv.gz" > "$work/regenerated.tsv"
gzip -dc "$source/app/src/test/resources/fidelity-firered-oracle.tsv.gz" | cmp - "$work/regenerated.tsv"
echo EXACT_PINNED_FIDELITY_SYNTHETIC_FIXTURE
venv/bin/python "$frontend/reference_fbank.py" "$work/package/fireredvad/core/audio_feat.py" "$work/model/cmvn.ark" "$work/neutral-ja.f32" "$work/feature-ref"
bash "$source/scripts/prepare-firered-fbank.sh"
cmake -S "$source/app/src/main/cpp/firered_fbank" -B "$work/native-fbank" -G Ninja \
    "-DFBANK_SOURCE_DIR=$source/third_party/kaldi-native-fbank" "-DKISSFFT_SOURCE_DIR=$source/third_party/firered-kissfft" -DCMAKE_BUILD_TYPE=Release
cmake --build "$work/native-fbank" --target studiosubtitle_firered_fbank --parallel 2
native="$work/native-fbank/libstudiosubtitle_firered_fbank.so"
test -f "$native"
readelf -lW "$native" | awk '/^[[:space:]]*LOAD / {n++; if ($NF!="0x4000") bad=1} END {exit !(n&&!bad)}'
test "$(nm -D --defined-only "$native" | awk '{print $NF}')" = Java_com_studiosubtitle_StudioFidelityFireRedFeatures_nativeRawFbank
if [[ "${STUDIO_FIDELITY_HELDOUT:-0}" == "1" ]]; then
    venv/bin/python "$source/tools/classic-fidelity-decoder-qa/test_heldout_inputs.py"
    venv/bin/python "$source/tools/classic-fidelity-decoder-qa/prepare_heldout.py" "$work/heldout-ja.f32"
fi
venv/bin/python "$qa/actual_fidelity_model.py" "$work/pinned" "$work/package" "$work/model" "$work/neutral-ja.f32" "$work/real"
# Independently validated current Kotlin compiler and native Java ORT binding:
mkdir -p compiler
fetch() { curl -fLsS --retry 3 --connect-timeout 15 --max-time 180 "$1" -o "$2"; }
while read -r sha group artifact version; do
    name="$artifact-$version.jar"
    test -f "compiler/$name" || fetch "https://repo.maven.apache.org/maven2/${group//.//}/$artifact/$version/$name" "compiler/$name"
    echo "$sha  compiler/$name" | sha256sum -c -
done <<'DEPS'
9fa8cdd1de0dccffe154c997d423ec6b5f53cd6d9177e3a77a9b0de03fb1bc81 org.jetbrains.kotlin kotlin-compiler-embeddable 2.0.21
f31cc53f105a7e48c093683bbd5437561d1233920513774b470805641bedbc09 org.jetbrains.kotlin kotlin-stdlib 2.0.21
9c111f8d08ade455566272d561921adc2b2cb6b7a4ccee38d9829c5e3a1ca6a3 org.jetbrains.kotlin kotlin-script-runtime 2.0.21
3277ac102ae17aad10a55abec75ff5696c8d109790396434b496e75087854203 org.jetbrains.kotlin kotlin-reflect 1.6.10
b1a0a73c5022f8dd05a638c6b76b2bd7361818a1f3860ff2644133b1dd2bdb03 org.jetbrains.kotlin kotlin-daemon-embeddable 2.0.21
c5fd725bffab51846bf3c77db1383c60aaaebfe1b7fe2f00d23fe1b7df0a439d org.jetbrains.intellij.deps trove4j 1.0.20200330
c24c8bb27bb320c4a93871501a7e5e0c61607638907b197aef675513d4c820be org.jetbrains.kotlinx kotlinx-coroutines-core-jvm 1.6.4
ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478 org.jetbrains annotations 13.0
8e495b634469d64fb8acfa3495a065cbacc8a0fff55ce1e31007be4c16dc57d3 junit junit 4.13.2
66fdef91e9739348df7a096aa384a5685f4e875584cce89386a7a47251c4d8e9 org.hamcrest hamcrest-core 1.3
DEPS
ort="$work/ort-1.32.0.jar"
test -f "$ort" || fetch "https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar" "$ort"
echo "5f14563a52ac9dd5166c18b18ce837fd7589d4834e76e4e552c7b053d4b0538c  $ort" | sha256sum -c -

src="$source/app/src/main/java/com/studiosubtitle"
test="$source/app/src/test/java/com/studiosubtitle"
cp="$work/ort-1.32.0.jar:$work/compiler/kotlin-stdlib-2.0.21.jar:$work/compiler/junit-4.13.2.jar:$work/compiler/hamcrest-core-1.3.jar"
files=(StudioClassicFidelityPlan.kt StudioFidelityFireRedOrt.kt StudioFidelityFireRedFeatures.kt StudioSemanticScenes.kt StudioSemanticFeatures.kt StudioSemanticWard.kt StudioSemanticSilence.kt WardTileCache.kt)
paths=();for f in "${files[@]}"; do paths+=("$src/$f"); done
java -cp "$work/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -classpath "$cp" \
    "${paths[@]}" "$test/StudioClassicFidelityPlanTest.kt" "$test/StudioFidelityFireRedOrtTest.kt" "$test/StudioFidelityFireRedFeaturesTest.kt" "$frontend/FidelityFbankActualCli.kt" "$frontend/FidelityFbankFeaturesCli.kt" -d "$work/fidelity-host.jar"
cp="$source/app/src/test/resources:$work/fidelity-host.jar:$cp"
java -cp "$cp" org.junit.runner.JUnitCore com.studiosubtitle.StudioClassicFidelityPlanTest com.studiosubtitle.StudioFidelityFireRedOrtTest com.studiosubtitle.StudioFidelityFireRedFeaturesTest
/usr/bin/time -v timeout 180s java -Xmx512m -Djava.library.path="$work/native-fbank" -cp "$cp" com.studiosubtitle.FidelityFbankFeaturesCli "$work/feature-ref" "$work/model/cmvn.ark"
/usr/bin/time -v timeout 300s java -Xmx768m -Djava.library.path="$work/native-fbank" -cp "$cp" com.studiosubtitle.FidelityFbankActualCli "$work/real" "$work/real/firered-offline.onnx" "$(cat "$work/real/graph.sha")" "$work/model/cmvn.ark"
