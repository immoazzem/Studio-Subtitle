#!/usr/bin/env bash
# Only the actual public 72 MiB multilingual *tiny* weights. No large-v2 or accounts.
# Generated self-contained FP32 graphs are temporary and never uploaded.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)";qa="$root/tools/classic-fidelity-decoder-qa"
work="$(mkdir -p "$1";cd "$1";pwd)";cd "$work"
test "$(uname -m)" = aarch64
export OPENBLAS_NUM_THREADS=1 OMP_NUM_THREADS=1 NUMBA_NUM_THREADS=1 PYTHONDONTWRITEBYTECODE=1
fetch(){ curl -fLsS --retry 3 --connect-timeout 15 --max-time 240 "$1" -o "$2"; }
# Full pinned source, including the exact multilingual token ranks and MIT license.
git init -q whisper
git -C whisper fetch --quiet --depth=1 https://github.com/openai/whisper.git 5f86d1d86363843179951550570367b37c5d6f78
git -C whisper checkout --detach FETCH_HEAD
test "$(git -C whisper rev-parse HEAD)" = 5f86d1d86363843179951550570367b37c5d6f78
sha=65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9
curl -fLsS --retry 3 --connect-timeout 15 --max-time 200 --max-filesize 75572083 "https://openaipublic.azureedge.net/main/whisper/models/$sha/tiny.pt" -o tiny.pt
echo "$sha  tiny.pt" | sha256sum -c -;test "$(wc -c < tiny.pt)" = 75572083
fetch https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32 neutral-ja.f32
echo '826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  neutral-ja.f32' | sha256sum -c -
python3.12 -m venv venv
venv/bin/pip install --disable-pip-version-check --only-binary=:all: --index-url https://download.pytorch.org/whl/cpu 'torch==2.11.0+cpu'
venv/bin/pip install --disable-pip-version-check --only-binary=:all: 'onnx==1.20.1' 'numpy==2.5.5' 'tiktoken==0.14.0' 'numba==0.68.1' 'more-itertools==11.2.1' 'tqdm==4.70.2'
fetch https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/f29c2de62424ed92a01d53005acafe6ba9823c9f/tools/classic-balanced-large-v2-qa/prepare_distinct_fleurs.py prepare_distinct_fleurs.py
echo 'a2af1dca9ba5b6f5cad398d784d68fa0943af98c8dadaf204450c1ef053a530f  prepare_distinct_fleurs.py' | sha256sum -c -
venv/bin/python prepare_distinct_fleurs.py
echo '8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329  distinct-ja.f32' | sha256sum -c -
venv/bin/pip install --disable-pip-version-check 'srt==3.5.3'
up="https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav"
mkdir -p whisperjav/modules whisperjav/pipelines
for file in modules/whisper_pro_asr.py modules/segment_filters.py modules/srt_stitching.py pipelines/fidelity_pipeline.py; do fetch "$up/$file" "whisperjav/$file"; done
# The reference checks every source digest and the installed srt.py digest before use.
venv/bin/python "$qa/reference.py" "$work/whisper" "$work/tiny.pt" "$work/neutral-ja.f32" "$work/gold"
export JAVA_HOME="$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")"
cmake -S "$root/app/src/main/cpp/fidelity_logmel" -B native-logmel -G Ninja -DCMAKE_BUILD_TYPE=Release
cmake --build native-logmel --parallel 2
readelf -lW native-logmel/libstudiosubtitle_fidelity_mel.so | awk '/^[[:space:]]*LOAD / {n++;if($NF!="0x4000")bad=1} END {exit !(n&&!bad)}'
bash "$qa/fetch-jars.sh" "$work"
bash "$qa/compare.sh" "$work"
