#!/usr/bin/env bash
# Cache-only actual Fast project composition; never downloads model.bin.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
source="$root/project-source"
qa="$source/tools/classic-fast-sensitivity-qa"
native="$source/app/src/main/cpp/classic_ct2"
model="$root/tools/classic-balanced-large-v2-qa/large-v2-f0fe81560cb8b68660e564f55dd99207059c092e"
work="$(mktemp -d "${RUNNER_TEMP:-/tmp}/studio-fast-project.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
cd "$work"
mkdir upstream compiler
test -s "$model/model.bin"
test "$(stat -c %s "$model/model.bin")" = 3086912962
test -z "$(find "$model" -maxdepth 1 -type l -print -quit)"
(cd "$model"; sha256sum -c <<'SHA'
bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a  model.bin
d86b7a7664a12559d644aa210a32ce9a7e03913e794b7ea4fb7182de69e273a7  config.json
fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab  tokenizer.json
34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913  vocabulary.txt
SHA
)
fetch() { curl --fail --silent --show-error --location --retry 3 --connect-timeout 15 --max-time 180 "$1" -o "$2"; }
# Exact neutral FLEURS fixture already present in public repository history (CC BY 4.0);
# no customer/user media. SHA pins the previously tested 9-second source.
fetch 'https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32' neutral-ja.f32
echo '826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  neutral-ja.f32' | sha256sum -c -
upstream_pin=ed9a06cd89a93e47838f564998a6c09b655d7f43
for f in tokenizer.py transcribe.py feature_extractor.py vad.py; do
    fetch "https://raw.githubusercontent.com/SYSTRAN/faster-whisper/$upstream_pin/faster_whisper/$f" "upstream/$f"
done

# Exact public CTranslate2 source headers, without changing Android checkout.
ct2_pin=8d91aa08225004755360daa43deb62b35b1ed65d
git init -q ct2
git -C ct2 fetch -q --depth=1 https://github.com/OpenNMT/CTranslate2.git "$ct2_pin"
git -C ct2 checkout -q FETCH_HEAD
test "$(git -C ct2 rev-parse HEAD)" = "$ct2_pin"
# Use the official Linux AArch64 cp312 wheel; lock both wheel and native ELF hashes.
arch="$(uname -m)"
case "$arch" in
    aarch64)
        python3.12 -m venv venv
        wheel=ctranslate2-4.8.3-cp312-cp312-manylinux_2_27_aarch64.manylinux_2_28_aarch64.whl
        fetch "https://files.pythonhosted.org/packages/68/99/e08d28c28d45102c589fec3780a4410fe57d9e59a0839ad7f79dbc508cfb/$wheel" "$wheel"
        echo "1b9ff80ed67ce7974cb0eafdf7ad79407678b5bea70db934c0d20aaa9db57964  $wheel" | sha256sum -c -
        venv/bin/python -m pip install --disable-pip-version-check --only-binary=:all: "./$wheel" 'numpy==2.2.6' 'tokenizers==0.21.4'
        libhash=4794f77eb2b98a81628f58706ed0b173118ab9b804e28e2110023007c5ba5f87
        ;;
    x86_64)
        python3 -m venv venv
        venv/bin/python -m pip install --disable-pip-version-check --only-binary=:all: 'ctranslate2==4.8.3' 'numpy==2.2.6' 'tokenizers==0.21.4'
        libhash=9a28d257e726d2a3db337fa5e10f31cd190975955f6b3a9bb01801eb2f1e6975
        ;;
    *) echo "Unsupported Linux native host architecture: $arch" >&2; exit 1 ;;
esac
library="$(find "$work/venv/lib" -iname 'libctranslate2*.so*' -type f -print -quit)"
test -n "$library"
printf 'Pinned CT2 native wheel library: %s\n' "$(basename "$library")"
echo "$libhash  $library" | sha256sum -c -
readelf -h "$library" | grep Machine:
if [[ "$arch" == aarch64 ]]; then readelf -h "$library" | grep -q "Machine:.*AArch64"; fi
libdir="$(dirname "$library")"
export LD_LIBRARY_PATH="$libdir"
export UCX_LOG_LEVEL=error

g++ -std=c++17 -O2 -ffp-contract=off -pthread -I"$work/ct2/include" -I"$native" \
    "$native/classic_faster_features.cpp" "$native/classic_faster_batch.cpp" "$native/classic_faster_alignment.cpp" "$qa/FasterSensitivityCli.cpp" \
    "$library" -Wl,--no-undefined -Wl,-rpath,"$libdir" -Wl,-rpath-link,"$libdir" -o sensitivity-actual
readelf -h sensitivity-actual | grep -q 'Machine:.*AArch64'
# Exact public upstream option source, not hand-constructed profile defaults.
wj='https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav'
fetch "$wj/config/components/asr/stable_ts.py" upstream/stable_ts.py
fetch "$wj/config/legacy.py" upstream/legacy.py
fetch "$wj/modules/stable_ts_asr.py" upstream/stable_ts_asr.py
st='https://raw.githubusercontent.com/meizhong986/stable-ts-fix-setup/db1358dcc5f4ef7b252a64cdfa7f885e4d60d999/stable_whisper'
fetch "$st/whisper_word_level/faster_whisper.py" upstream/stable-faster.py
fetch "$st/utils.py" upstream/stable-utils.py
fetch "$st/non_whisper/transcribe.py" upstream/stable-non-whisper-transcribe.py
venv/bin/python -m pip install --disable-pip-version-check --only-binary=:all: 'onnxruntime==1.32.0' 'pydantic==2.13.4'
fetch "https://raw.githubusercontent.com/SYSTRAN/faster-whisper/$upstream_pin/faster_whisper/assets/silero_vad_v6.onnx" silero-v6.onnx
echo '914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9  silero-v6.onnx' | sha256sum -c -
sv='https://raw.githubusercontent.com/snakers4/silero-vad/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/src/silero_vad'
fetch "$sv/data/silero_vad.onnx" stable-silero.onnx
echo 'f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31  stable-silero.onnx' | sha256sum -c -
mkdir -p upstream/timing
fetch "$st/result.py" upstream/timing/result.py
fetch "$st/stabilization/__init__.py" upstream/timing/stabilization.py
fetch "$st/stabilization/utils.py" upstream/timing/utils.py
fetch "$st/default.py" upstream/timing/default.py
fetch "$st/utils.py" upstream/timing/stable_root_utils.py
cp upstream/transcribe.py upstream/vad.py upstream/timing/
fetch "$wj/modules/srt_stitching.py" upstream/timing/srt_stitching.py
venv/bin/python -m pip install --disable-pip-version-check 'srt==3.5.3'
# Existing exact CC-BY neutral scene fixture; no external or user media.
venv/bin/python - <<'PY'
import numpy as np,hashlib
x=np.fromfile('neutral-ja.f32',dtype='<f4')
raw=np.concatenate([x,x,np.zeros(480000,np.float32),x,x])
pcm=(np.clip(np.floor(raw*32768),-32768,32767)/32768).astype('<f4')
assert hashlib.sha256(pcm.tobytes()).hexdigest()=='a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a'
pcm.tofile('fast-real-66s.f32')
PY
# Reuse checksum-pinned compiler + actual Java ARM64 ORT, then compile the
# genuine app project orchestrator and small host-only native transport.
old="$source/tools/classic-faster-qa"
new="$source/tools/classic-fast-project-qa"
bash "$old/compile-stable-tools.sh" "$source" "$work"
src="$source/app/src/main/java/com/studiosubtitle"
cp="$work/stable-tools.jar:$work/ort-1.32.0.jar:$work/compiler/kotlin-stdlib-2.0.21.jar:$work/compiler/junit-4.13.2.jar:$work/compiler/hamcrest-core-1.3.jar"
files=(StudioClassicFastPlan.kt StudioSemanticScenes.kt StudioSemanticFeatures.kt StudioSemanticWard.kt StudioSemanticSilence.kt WardTileCache.kt
       StudioClassicFastTiming.kt StudioFastQaHistory.kt StudioFasterQaHistory.kt StudioClassicFastProjectQa.kt)
paths=(); for f in "${files[@]}"; do paths+=("$src/$f"); done
java -cp "$work/compiler/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 \
    -Xfriend-paths="$work/stable-tools.jar" -classpath "$cp" "${paths[@]}" "$new/FastProjectActualCli.kt" -d "$work/fast-project-tools.jar"
cp="$work/fast-project-tools.jar:$cp"
mkdir -p "$work/composed"
# No overlapping loaded recognition models; finish true native subprocesses
# and Java postprocessing before starting the independent Python ASR oracle.
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=4
/usr/bin/time -v timeout 1500s java -Xmx768m -cp "$cp" com.studiosubtitle.FastProjectActualCli \
    "$work/fast-real-66s.f32" "$work/silero-v6.onnx" "$work/stable-silero.onnx" "$model" "$work/sensitivity-actual" "$work/composed"
PYTHONPATH="$source/tools/classic-fast-sensitivity-qa:$old" /usr/bin/time -v timeout 1500s venv/bin/python "$new/compare_actual_fast_project.py" \
    "$work/fast-real-66s.f32" "$model" "$work/upstream" "$work/silero-v6.onnx" "$work/stable-silero.onnx" "$work/composed"
