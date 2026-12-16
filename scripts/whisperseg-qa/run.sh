#!/usr/bin/env bash
set -euo pipefail
repo="$(pwd)"
d="$(mktemp -d)"
trap 'rm -rf "$d"' EXIT
cp scripts/whisperseg-qa/HostFrontend.kt scripts/whisperseg-qa/WhisperSegSmoke.kt scripts/whisperseg-qa/reference.py "$d/"
cd "$d"
m=https://maven-central.storage-download.googleapis.com/maven2
hf=https://huggingface.co
model="$hf/TransWithAI/Whisper-Vad-EncDec-ASMR-onnx/resolve/6ac29e2cbf2f4f8e9b639861766a8639dd666e9c/model.onnx"
fixture="$hf/csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/2365baeacb507f821a0c8120fcee3d484dba7a07/test_wavs/ja.wav"
mkdir kt
pids=()
for p in \
org/jetbrains/kotlin/kotlin-compiler-embeddable/2.0.21/kotlin-compiler-embeddable-2.0.21.jar \
org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar \
org/jetbrains/kotlin/kotlin-script-runtime/2.0.21/kotlin-script-runtime-2.0.21.jar \
org/jetbrains/kotlin/kotlin-daemon-embeddable/2.0.21/kotlin-daemon-embeddable-2.0.21.jar \
org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar \
org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.6.4/kotlinx-coroutines-core-jvm-1.6.4.jar \
org/jetbrains/annotations/13.0/annotations-13.0.jar; do
  curl -fsSL --retry 2 --max-time 120 "$m/$p" -o "kt/${p##*/}" & pids+=($!)
done
curl -fsSL --retry 2 --max-time 180 "$model" -o model.onnx & pids+=($!)
curl -fsSL --retry 2 --max-time 90 "$fixture" -o ja-fixture.wav & pids+=($!)
curl -fsSL --retry 2 --max-time 120 "$m/com/microsoft/onnxruntime/onnxruntime/1.32.0/onnxruntime-1.32.0.jar" -o ort.jar & pids+=($!)
curl -fsSL --retry 2 --max-time 120 "$m/com/microsoft/onnxruntime/onnxruntime-android/1.32.0/onnxruntime-android-1.32.0.aar" -o ort.aar & pids+=($!)
failed=0
for pid in "${pids[@]}"; do wait "$pid" || failed=1; done
if [[ "$failed" != 0 ]]; then ls -lh kt .; exit 1; fi
echo 'cd47513515766d57f740e3094440dbbca9ab87e026b9cf21540d7ad588c0e047  model.onnx' | sha256sum -c -
echo '460bd8dccb0d2a5f4e29c628f837be4082d13defc64c3fc21dd1b6bb0e119095  ja-fixture.wav' | sha256sum -c -
mkdir elf
for f in libonnxruntime.so libonnxruntime4j_jni.so; do
  unzip -p ort.aar "jni/arm64-v8a/$f" > "elf/$f"
  readelf -lW "elf/$f" | awk '/^[[:space:]]*LOAD/ { print; n++; if ($NF!="0x4000" && $NF!="0x10000") bad=1 } END { exit (!n || bad) }'
done
unzip -p ort.aar classes.jar > ort-android.jar
src="$repo/app/src/main/java/com/studiosubtitle"
java -cp 'kt/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath kt/kotlin-stdlib-2.0.21.jar:ort-android.jar -d front.jar HostFrontend.kt WhisperSegSmoke.kt "$src"/WhisperSeg{Features,Runtime,Decoder}.kt
python3 -m venv venv
venv/bin/pip -q install --disable-pip-version-check numpy==2.3.5 scipy==1.17.0 onnxruntime==1.24.3
OPENBLAS_NUM_THREADS=2 venv/bin/python reference.py
java -cp front.jar:kt/kotlin-stdlib-2.0.21.jar:ort.jar com.studiosubtitle.WhisperSegSmokeKt model.onnx
OPENBLAS_NUM_THREADS=2 venv/bin/python - <<'PY'
import numpy as np
import onnxruntime as ort
settings=ort.SessionOptions()
settings.intra_op_num_threads=2
model=ort.InferenceSession('model.onnx', providers=['CPUExecutionProvider'], sess_options=settings)
for name in ('silence','speech'):
    mel=np.fromfile(name+'.reference',dtype='<f4').reshape(1,80,3000)
    logits=model.run(None,{model.get_inputs()[0].name:mel})[0].ravel()
    ref=np.exp(-np.logaddexp(0,-logits))
    got=np.fromfile(name+'.detected',dtype='<f4')
    difference=float(np.max(abs(got-ref)))
    print(name, 'max ONNX probability error:',difference)
    assert difference < 0.0005
PY
