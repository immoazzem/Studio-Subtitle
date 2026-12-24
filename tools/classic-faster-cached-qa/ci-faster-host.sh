#!/usr/bin/env bash
# Explicit cache-only actual Linux native batch verification. Never downloads model.bin.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
source="$root/faster-source"
qa="$source/tools/classic-faster-qa"
native="$source/app/src/main/cpp/classic_ct2"
model="$root/tools/classic-balanced-large-v2-qa/large-v2-f0fe81560cb8b68660e564f55dd99207059c092e"
work="$(mktemp -d "${RUNNER_TEMP:-/tmp}/studio-faster-native.XXXXXXXX")"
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
    "$native/classic_faster_features.cpp" "$native/classic_faster_batch.cpp" "$native/classic_faster_alignment.cpp" "$qa/FasterAlignedCli.cpp" \
    "$library" -Wl,--no-undefined -Wl,-rpath,"$libdir" -Wl,-rpath-link,"$libdir" -o faster-actual
readelf -h faster-actual | grep -q 'Machine:.*AArch64'
g++ -std=c++17 -O2 -ffp-contract=off -pthread -I"$work/ct2/include" -I"$native" \
    "$native/classic_faster_features.cpp" "$native/classic_faster_alignment.cpp" "$root/tools/classic-faster-cached-qa/FrozenFeatureProbe.cpp" \
    "$library" -Wl,--no-undefined -Wl,-rpath,"$libdir" -Wl,-rpath-link,"$libdir" -o frozen-probe
readelf -h frozen-probe | grep -q 'Machine:.*AArch64'
# Load exact pinned stable-ts source and official small JIT/ONNX detector, separate from speech checkpoint.
st=https://raw.githubusercontent.com/meizhong986/stable-ts-fix-setup/db1358dcc5f4ef7b252a64cdfa7f885e4d60d999/stable_whisper
sv=https://raw.githubusercontent.com/snakers4/silero-vad/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/src/silero_vad
for f in result.py default.py; do fetch "$st/$f" "upstream/$f"; done
fetch "$st/stabilization/__init__.py" upstream/stabilization.py
fetch "$st/stabilization/utils.py" upstream/utils.py
fetch "$st/stabilization/silero_vad.py" upstream/stable_silero_vad.py
fetch "$st/utils.py" upstream/stable_root_utils.py
fetch "$sv/utils_vad.py" upstream/silero_utils.py
fetch "$sv/data/silero_vad.jit" upstream/stable-silero.jit
fetch "$sv/data/silero_vad.onnx" upstream/stable-silero.onnx
venv/bin/python -m pip install --disable-pip-version-check --only-binary=:all: --index-url https://download.pytorch.org/whl/cpu 'torch==2.11.0+cpu'
venv/bin/python -m pip install --disable-pip-version-check --only-binary=:all: 'tqdm==4.70.2' 'onnxruntime==1.32.0'
bash "$qa/compile-stable-tools.sh" "$source" "$work"
stable_cp="$work/stable-tools.jar:$work/ort-1.32.0.jar:$work/compiler/kotlin-stdlib-2.0.21.jar"
venv/bin/python "$qa/verify_faster_prompt.py" upstream/tokenizer.py upstream/transcribe.py "$model/config.json" "$model/tokenizer.json" "$native/classic_faster_batch.cpp"
/usr/bin/time -v timeout 1350s venv/bin/python "$root/tools/classic-faster-cached-qa/compare_actual_alignment.py" "$work/faster-actual" "$model" "$work/neutral-ja.f32" "$work/upstream" "$work/frozen-probe" "$work/stable-tools.jar" "$work/compiler/kotlin-stdlib-2.0.21.jar"
/usr/bin/time -v timeout 240s venv/bin/python "$qa/compare_actual_stable_timeline.py" "$work" "$work/upstream" "$stable_cp"

# Verify independent utterances, not just the repeated stress source. Acquires only
# the prior byte-pinned CC BY 4.0 fixture WAVs and the 1.25 MB Silero VAD detector.
# The same restored/verifed Whisper model directory is reused; no fresh ASR weights.
venv/bin/python -m pip install --disable-pip-version-check --only-binary=:all: 'onnxruntime==1.32.0'
fetch "https://raw.githubusercontent.com/SYSTRAN/faster-whisper/$upstream_pin/faster_whisper/assets/silero_vad_v6.onnx" silero-v6.onnx
echo '914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9  silero-v6.onnx' | sha256sum -c -
venv/bin/python "$root/tools/classic-balanced-large-v2-qa/prepare_distinct_fleurs.py"
/usr/bin/time -v timeout 1000s venv/bin/python "$root/tools/classic-faster-cached-qa/compare_actual_alignment.py" "$work/faster-actual" "$model" "$work/distinct-ja.f32" "$work/upstream" "$work/frozen-probe" "$work/stable-tools.jar" "$work/compiler/kotlin-stdlib-2.0.21.jar" "$work/silero-v6.onnx"

/usr/bin/time -v timeout 240s venv/bin/python "$qa/compare_actual_stable_timeline.py" "$work" "$work/upstream" "$stable_cp"
