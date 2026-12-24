#!/usr/bin/env bash
# Standard Linux native host QA only, no Android/release claim.
set -euo pipefail
root="$(cd "$(dirname "$0")/../.." && pwd)"
qa="$root/tools/classic-balanced-large-v2-qa"
src="$root/app/src/main/java/com/studiosubtitle"
native="$root/app/src/main/cpp/classic_ct2"
model="$qa/large-v2-f0fe81560cb8b68660e564f55dd99207059c092e"
work="$(mktemp -d "${RUNNER_TEMP:-/tmp}/studio-balanced-native.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
cd "$work"
mkdir compiler upstream
test -s "$model/model.bin"
test "$(stat -c %s "$model/model.bin")" = 3086912962
(cd "$model"; sha256sum -c <<'SHA'
bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a  model.bin
d86b7a7664a12559d644aa210a32ce9a7e03913e794b7ea4fb7182de69e273a7  config.json
fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab  tokenizer.json
34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913  vocabulary.txt
SHA
)
ln -s "$model" model
fetch() { curl --fail --silent --show-error --location --retry 3 --connect-timeout 15 --max-time 180 "$1" -o "$2"; }
# Exact neutral FLEURS fixture already present in public repository history (CC BY 4.0);
# no customer/user media. SHA pins the previously tested 9-second source.
fetch 'https://raw.githubusercontent.com/immoazzem/Studio-Subtitle/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa/neutral-ja.f32' neutral-ja.f32
echo '826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  neutral-ja.f32' | sha256sum -c -
upstream_pin=ed9a06cd89a93e47838f564998a6c09b655d7f43
for f in tokenizer.py transcribe.py vad.py; do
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
g++ -std=c++17 -O2 -shared -fPIC -fvisibility=hidden -ffp-contract=off -pthread \
    -I"$work/ct2/include" -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    "$native/classic_mel.cpp" "$native/classic_tokenizer.cpp" "$native/classic_jni.cpp" \
    "$native/classic_long_jni.cpp" "$native/classic_balanced_jni.cpp" \
    "$library" -Wl,--version-script="$native/exports.map" -Wl,--no-undefined \
    -Wl,-rpath,"$libdir" -Wl,-rpath-link,"$libdir" -o libstudiosubtitle_classic_ct2.so
readelf -h libstudiosubtitle_classic_ct2.so | grep Machine:
if [[ "$arch" == aarch64 ]]; then readelf -h libstudiosubtitle_classic_ct2.so | grep -q "Machine:.*AArch64"; fi
nm -D --defined-only libstudiosubtitle_classic_ct2.so | awk '{print $3}' | grep '^Java_' | sort > actual.exports
sed -n 's/^[[:space:]]*\(Java_[^;]*\);[[:space:]]*$/\1/p' "$native/exports.map" | sort > expected.exports
diff -u expected.exports actual.exports
test "$(wc -l < actual.exports)" -eq 11

# The previously verified Kotlin 2.0.21 toolchain, byte-pinned from host QA.
while read -r sha group artifact version; do
    name="$artifact-$version.jar"
    fetch "https://repo.maven.apache.org/maven2/${group//.//}/$artifact/$version/$name" "compiler/$name"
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
DEPS
files=(
  Subtitle.kt StudioClassicCacheLease.kt StudioClassicPreviewAssets.kt
  StudioClassicBalancedMultiTrial.kt StudioClassicCt2.kt StudioClassicBalancedNative.kt
  StudioClassicSpeechMap.kt StudioClassicBundleContract.kt StudioClassicCommittedTiming.kt
  StudioClassicBalancedAllocation.kt StudioClassicBalancedDuration.kt StudioClassicBalancedPunctuation.kt
  StudioClassicBalancedSmoothing.kt VerifiedModelCopy.kt StudioClassicBalancedAlignment.kt
  StudioClassicBalancedSessionScope.kt StudioClassicBalancedWords.kt StudioClassicCommittedAlignment.kt
  StudioClassicLongTrial.kt StudioClassicSeek.kt StudioSileroV6Spans.kt StudioClassicBalancedJob.kt
)
sources=()
for f in "${files[@]}"; do sources+=("$src/$f"); done
java -cp 'compiler/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
    -classpath compiler/kotlin-stdlib-2.0.21.jar -d actual-native.jar \
    "${sources[@]}" "$qa/ActualNativeMultiCli.kt"
set +e
/usr/bin/time -v timeout 600s java -Xmx768m -Djava.library.path="$work" \
    -cp actual-native.jar:compiler/kotlin-stdlib-2.0.21.jar \
    com.studiosubtitle.ActualNativeMultiCli "$model" neutral-ja.f32 multi corrected-multi \
    > corrected-multi.log 2>&1
rc=$?
set -e
cat corrected-multi.log
if [[ "$rc" == 0 && -s corrected-multi/actual.srt ]]; then
    grep -F 'ACTUAL_RESULT status=COMPLETE' corrected-multi.log
    venv/bin/python "$qa/verify_actual_native_timeline.py" multi corrected-multi
    echo 'CORRECTED_LONG_NATIVE_HOST_QA_COMPLETE'
else
    # A partial or incomplete run is a diagnostic outcome, never a passing result.
    if [[ ! -e corrected-multi/actual.srt && -e corrected-multi/window-1.cta2 ]]; then
        venv/bin/python "$qa/verify_actual_native_timeline.py" multi corrected-multi --prefix-only || true
    fi
    echo "Corrected actual native multi-window run did not complete; exit=$rc" >&2
    exit 1
fi

# Distinguish frame/DTW agreement from utterance recall. Only signed FLEURS
# endpoint WAVs are read; no transcript is passed to the native recognizer.
venv/bin/python "$qa/test_acoustic_coverage.py"
set +e
(
set -euo pipefail
fetch 'https://raw.githubusercontent.com/meizhong986/WhisperJAV/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798/whisperjav/config/components/asr/faster_whisper.py' upstream/whisperjav_faster_whisper.py
g++ -std=c++17 -O2 -ffp-contract=off -pthread -I"$work/ct2/include" -I"$native" \
    "$native/classic_mel.cpp" "$qa/CoverageAblation.cpp" "$library" -Wl,--no-undefined \
    -Wl,-rpath,"$libdir" -Wl,-rpath-link,"$libdir" -o coverage-probe
timeout 360s ./coverage-probe "$model" corrected-multi/terminal-window.f32 > repetition-controls.txt
venv/bin/python "$qa/inspect_repeated_source.py" | tee repeated-inspection.log
)
diag_rc=$?
set -e
venv/bin/python "$qa/prepare_distinct_fleurs.py"

set +e
/usr/bin/time -v timeout 600s java -Xmx768m -Djava.library.path="$work" \
    -cp actual-native.jar:compiler/kotlin-stdlib-2.0.21.jar \
    com.studiosubtitle.ActualNativeMultiCli "$model" distinct-ja.f32 distinct distinct-out \
    > distinct-out.log 2>&1
rc=$?
set -e
cat distinct-out.log
if [[ "$rc" == 0 && -s distinct-out/actual.srt ]]; then
    grep -F 'ACTUAL_RESULT status=COMPLETE' distinct-out.log
    venv/bin/python "$qa/verify_actual_native_timeline.py" distinct distinct-out | tee distinct-oracle.log
    venv/bin/python "$qa/acoustic_coverage.py" distinct-out/actual.srt
    echo 'DISTINCT_SOURCE_NATIVE_COVERAGE_COMPLETE'
else
    echo "No complete distinct-speech export. Exit=$rc. Do not infer acoustic coverage." >&2
    exit 1
fi

test "$diag_rc" -eq 0
