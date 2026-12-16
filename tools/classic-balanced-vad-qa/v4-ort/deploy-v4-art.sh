#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d "${RUNNER_TEMP:?}/studio-v4-art.XXXXXXXX")"
sdk="${ANDROID_HOME:?}"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
fixture_root="${GITHUB_WORKSPACE:?}/.classic-existing-fixture"
avd=studio_v4_art_x86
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
mkdir -p "$root"/{payload,jars,bin,stage,dex} "$ANDROID_AVD_HOME"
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
    'ndk;27.2.12479018' "$image"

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
download https://raw.githubusercontent.com/snakers4/silero-vad/915dd3d639b8333a52e001af095f87c5b7f1e0ac/files/silero_vad.onnx "$root/stage/v4.onnx"
echo "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28  $root/stage/v4.onnx" | sha256sum --check --strict
[[ "$(stat -c %s "$root/stage/v4.onnx")" = 1807522 ]]
cp "$root/payload/neutral-ja.f32" "$here/expected.txt" "$root/stage/"
aar="$root/jars/onnxruntime-android-1.32.0.aar"
unzip -p "$aar" classes.jar > "$root/ort.jar"
for lib in libonnxruntime.so libonnxruntime4j_jni.so; do
    unzip -p "$aar" "jni/x86_64/$lib" > "$root/stage/$lib"
    test -s "$root/stage/$lib"
done
ndk="$sdk/ndk/27.2.12479018"
cp "$ndk/toolchains/llvm/prebuilt/linux-x86_64/sysroot/usr/lib/x86_64-linux-android/libc++_shared.so" "$root/stage/"
fp="$GITHUB_WORKSPACE/app/src/main/java/com/studiosubtitle/StudioSileroV6Spans.kt"
[[ "$(git hash-object "$fp")" = de84cc7c074795be78b30d061dfe6b3c05f56a22 ]]
timeout 120 kotlinc -jvm-target 17 -classpath "$sdk/platforms/android-35/android.jar:$root/ort.jar" -d "$root/code.jar" \
    "$here/V4.kt" "$here/V4Art.kt" "$here/../Probe.kt" "$fp"
timeout 120 "$sdk/build-tools/35.0.0/d8" --min-api 28 --lib "$sdk/platforms/android-35/android.jar" --output "$root/dex" \
    "$root/code.jar" "$root/ort.jar" "$KOTLIN_STDLIB_JAR"
(cd "$root/dex"; zip -q "$root/stage/qa.jar" classes*.dex)
rm -rf -- "$root/jars" "$ndk"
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
    echo "Silero V4 ART trial requires 10 GiB available after SDK setup; found ${available:-unknown} MiB." >&2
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
remote=/data/local/tmp/studio-v4-art
timeout 25 "$adb" -s "$ANDROID_SERIAL" shell mkdir "$remote"
timeout 90 "$adb" -s "$ANDROID_SERIAL" push "$root/stage/." "$remote/" >/dev/null
if ! timeout 180 "$adb" -s "$ANDROID_SERIAL" shell -T "export LD_LIBRARY_PATH=$remote CLASSPATH=$remote/qa.jar; /system/bin/app_process64 -Djava.library.path=$remote /system/bin com.studiosubtitle.V4Art $remote" > "$root/v4.log" 2>&1; then
    echo 'Silero V4 Android runtime failed; private raw diagnostics withheld.' >&2
    # Sanitized stack positions only, useful if model session creation or ART linkage fails.
    grep -Eo 'com\.studiosubtitle\.(V4Art|StudioSileroV4TrialOrt)\.[A-Za-z0-9_]+\([A-Za-z0-9_.-]+:[0-9]+\)' "$root/v4.log" | head -n 20 >&2 || true
    exit 1
fi
grep -xq STUDIO_SILERO_V4_ANDROID_ART_PASS "$root/v4.log"
grep -Ex 'V4_SPANS [0-2] [0-9]+ [0-9]+|V4_TELEMETRY [0-9]+ [0-9]+|STUDIO_SILERO_V4_ANDROID_ART_PASS' "$root/v4.log"
