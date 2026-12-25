#!/usr/bin/env bash
# Temporary CI-only graph preparation; no assets or reference transcriptions in APK/artifacts.
set -euo pipefail
repo="$(pwd)"; work="${1:?temporary directory}"; mkdir -p "$work/model" "$work/graphs" "$work/pkg"; cd "$work"
fetch() { curl -LfsS --retry 3 --max-filesize "$3" --max-time 240 "$1" -o "$2"; }
fetch https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32 neutral.f32 700000
sha=65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9
fetch "https://openaipublic.azureedge.net/main/whisper/models/$sha/tiny.pt" tiny.pt 75572083
hf='https://huggingface.co/FireRedTeam/FireRedVAD/resolve/3ffcd1a5a7315fd049e1826736677b37a9ca6043/VAD'
fetch "$hf/model.pth.tar" model/model.pth.tar 2368049
fetch "$hf/cmvn.ark" model/cmvn.ark 1311
echo "$sha  tiny.pt" | sha256sum -c -
echo '826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  neutral.f32' | sha256sum -c -
git init -q whisper; git -C whisper fetch --depth=1 -q https://github.com/openai/whisper.git 5f86d1d86363843179951550570367b37c5d6f78
git -C whisper checkout -q --detach FETCH_HEAD
test "$(git -C whisper rev-parse HEAD)" = 5f86d1d86363843179951550570367b37c5d6f78
python3.12 -m venv venv
venv/bin/pip -q install --only-binary=:all: --index-url https://download.pytorch.org/whl/cpu 'torch==2.11.0+cpu'
venv/bin/pip -q install --only-binary=:all: 'numpy==2.5.2' 'onnx==1.20.1' 'onnxruntime==1.32.0' 'tiktoken==0.14.0' 'numba==0.68.1' 'more-itertools==11.2.1' 'tqdm==4.70.2' 'kaldi-native-fbank==1.22.3' 'kaldiio==2.18.1' 'soundfile==0.12.1' 'pydantic==2.13.4' 'pyyaml==6.0.3'
venv/bin/pip -q install 'textgrid==1.6.1'
venv/bin/pip -q download --no-deps --only-binary=:all: 'fireredvad==0.0.2'
echo '7aca392e5d6ab22add80f5920561928bf2cd4adc7474b6d20952257941a11cf5  fireredvad-0.0.2-py3-none-any.whl' | sha256sum -c -
venv/bin/python -m zipfile -e fireredvad-0.0.2-py3-none-any.whl pkg
export STUDIO_ANDROID_GRAPHS_ONLY=1 OMP_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1 NUMBA_NUM_THREADS=1
venv/bin/python "$repo/tools/classic-fidelity-decoder-qa/reference.py" "$work/whisper" "$work/tiny.pt" "$work/neutral.f32" "$work/graphs"
venv/bin/python "$repo/tools/classic-fidelity-qa/actual_fidelity_model.py" "$work" "$work/pkg" "$work/model" "$work/neutral.f32" "$work/graphs"
cp model/cmvn.ark graphs/
(cd graphs && sha256sum -c - <<'HASH'
e1053e92e243db88384c46ac0bea9b3300a6d73639e0095896df51acca64ed7d  encoder.onnx
b8e1f1ae9e1ff7aa926575974fda547e14b7384596266f896c6cae2df8973a4c  decoder.onnx
5cf35c2defab37df3d68095f663d333ea2f9c54dce84d584caa434ca2a9f645d  alignment.onnx
b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126  multilingual.tiktoken
4b28743468c1b93e3ec4877b1b04000bbc4038d05021ea6bc21585880be58047  firered-offline.onnx
c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473  cmvn.ark
HASH
)
venv/bin/python -c 'import numpy as n, soundfile as s;s.write("neutral.wav",n.fromfile("neutral.f32","<f4"),16000,subtype="PCM_16")'
