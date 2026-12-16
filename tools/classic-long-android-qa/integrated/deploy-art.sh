#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d "${RUNNER_TEMP:?}/studio-long-art.XXXXXXXX")"
sdk="${ANDROID_HOME:?}"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
fixture_root="${GITHUB_WORKSPACE:?}/.classic-existing-fixture"
avd=studio_classic_long_x86
image='system-images;android-35;google_apis;x86_64'
pid=
export ANDROID_SERIAL=emulator-5554 ANDROID_AVD_HOME="$root/avd"
cleanup() {
    if [[ -n "$pid" ]]; then
        timeout 8 "$adb" -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1 || true
        kill "$pid" 2>/dev/null || true
    fi
    rm -rf -- "$root"
}
trap cleanup EXIT
[[ "$(uname -m)" = x86_64 && -r /dev/kvm && -w /dev/kvm ]]
mkdir -p "$root"/{payload/model,jars,bin} "$ANDROID_AVD_HOME"
test "$(git -C "$fixture_root" rev-parse HEAD)" = 01dd5115cc319bd027660a73f8174894aa9998aa
cp "$fixture_root/tools/classic-ct2-qa/neutral-ja.f32" "$root/payload/"
echo "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd  $root/payload/neutral-ja.f32" | sha256sum --check --strict
rm -rf -- "$fixture_root"

# Fresh GitHub-hosted runner only. Reclaim baked, unrelated toolchains first,
# rather than shrinking /data below API 35's effective minimum.
[[ "${GITHUB_ACTIONS:-}" = true && "${RUNNER_ENVIRONMENT:-}" = github-hosted ]]
sudo rm -rf -- /usr/share/dotnet /usr/local/lib/ghc /opt/ghc
for candidate in "$sdk"/ndk/*; do
    [[ -d "$candidate" && "${candidate##*/}" != 27.2.12479018 ]] || continue
    sudo rm -rf -- "$candidate"
done
set +o pipefail
yes | "$sdkmanager" --licenses >/dev/null
set -o pipefail
timeout 460 "$sdkmanager" --install platform-tools emulator 'platforms;android-35' 'build-tools;35.0.0' \
    'ndk;27.2.12479018' 'cmake;3.22.1' "$image"

download() {
    curl --proto '=https' --proto-redir '=https' --fail --silent --show-error --location \
        --retry 2 --retry-max-time 180 --max-time 150 "$1" --output "$2"
}
maven=https://repo.maven.apache.org/maven2
artifact() {
    local path="$1" hash="$2" file="$root/jars/${1##*/}"
    download "$maven/$path" "$file"
    echo "$hash  $file" | sha256sum --check --strict
}
artifact org/jetbrains/kotlin/kotlin-compiler-embeddable/2.0.21/kotlin-compiler-embeddable-2.0.21.jar 9fa8cdd1de0dccffe154c997d423ec6b5f53cd6d9177e3a77a9b0de03fb1bc81
artifact org/jetbrains/kotlin/kotlin-stdlib/2.0.21/kotlin-stdlib-2.0.21.jar f31cc53f105a7e48c093683bbd5437561d1233920513774b470805641bedbc09
artifact org/jetbrains/kotlinx/kotlinx-coroutines-core-jvm/1.6.4/kotlinx-coroutines-core-jvm-1.6.4.jar c24c8bb27bb320c4a93871501a7e5e0c61607638907b197aef675513d4c820be
artifact org/jetbrains/intellij/deps/trove4j/1.0.20200330/trove4j-1.0.20200330.jar c5fd725bffab51846bf3c77db1383c60aaaebfe1b7fe2f00d23fe1b7df0a439d
artifact org/jetbrains/annotations/13.0/annotations-13.0.jar ace2a10dc8e2d5fd34925ecac03e4988b2c0f851650c94b8cef49ba1bd111478
artifact com/microsoft/onnxruntime/onnxruntime-android/1.32.0/onnxruntime-android-1.32.0.aar 8e8dbb412ed4939675a157702f0c1e3621b436a645af7f7244536ac20bfad628
export CLASSIC_COMPILER_DIR="$root/jars" KOTLIN_STDLIB_JAR="$root/jars/kotlin-stdlib-2.0.21.jar"
cat > "$root/bin/kotlinc" <<'KOTLIN'
#!/usr/bin/env bash
set -euo pipefail
if [[ "$*" = -version ]]; then
    exec java -cp "$CLASSIC_COMPILER_DIR/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -version
fi
args=()
while (($#)); do
    if [[ "$1" = -classpath ]]; then
        args+=("$1" "$2:$KOTLIN_STDLIB_JAR")
        shift 2
    else
        args+=("$1")
        shift
    fi
done
exec java -cp "$CLASSIC_COMPILER_DIR/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect "${args[@]}"
KOTLIN
chmod 0700 "$root/bin/kotlinc"
export PATH="$root/bin:$PATH"
tiny=https://huggingface.co/Systran/faster-whisper-tiny/resolve/d90ca5fe260221311c53c58e660288d3deb8d356
for file in model.bin config.json vocabulary.txt tokenizer.json; do
    download "$tiny/$file" "$root/payload/model/$file"
done
download https://raw.githubusercontent.com/SYSTRAN/faster-whisper/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper/assets/silero_vad_v6.onnx "$root/payload/silero.onnx"
(cd "$root/payload"; sha256sum --check --strict "$here/payload.sha256")
timeout 150 bash "$GITHUB_WORKSPACE/scripts/prepare-classic-ct2.sh"
ct2="$GITHUB_WORKSPACE/third_party/ctranslate2"
timeout 60 git -C "$ct2" submodule update --init --depth=1 -- third_party/cpu_features
[[ "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" = 8a494eb1e158ec2050e5f699a504fbc9b896a43b ]]
abi_root="$sdk/system-images/android-35/google_apis/x86_64"
test -f "$abi_root/system.img"
printf 'no\n' | "$sdk/cmdline-tools/latest/bin/avdmanager" create avd --force \
    --name "$avd" --package "$image" --path "$ANDROID_AVD_HOME/$avd.avd"
test -r "$ANDROID_AVD_HOME/$avd.ini"
test -r "$ANDROID_AVD_HOME/$avd.avd/config.ini"
"$emulator" -list-avds | grep -xF "$avd"
"$emulator" -accel-check
available="$(df -Pm "$ANDROID_AVD_HOME" | awk 'NR == 2 {print $4}')"
if [[ ! "$available" =~ ^[0-9]+$ ]] || (( available < 10240 )); then
    echo "Classic long Android trial requires 10 GiB available after SDK setup; found ${available:-unknown} MiB." >&2
    exit 1
fi
"$emulator" -avd "$avd" -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -accel on -memory 3072 > "$root/emulator.log" 2>&1 &
pid=$!
ready=false
for ((attempt=0; attempt<65; attempt++)); do
    kill -0 "$pid" 2>/dev/null || break
    if [[ "$(timeout 3 "$adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" = 1 ]]; then
        ready=true; break
    fi
    sleep 2
done
if [[ "$ready" != true ]]; then
    tail -n 80 "$root/emulator.log" >&2
    exit 1
fi
timeout 650 bash "$here/run-art.sh" "$here/overlay" "$root/payload" "$ct2" \
    "$root/jars/onnxruntime-android-1.32.0.aar" "$root/trial"
