#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d "${RUNNER_TEMP:?}/studio-tiny-ruy.XXXXXXXX")"
sdk="${ANDROID_HOME:?}"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
fixture_root="${GITHUB_WORKSPACE:?}/.classic-existing-fixture"
avd=studio_tiny_ruy_x86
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
mkdir -p "$root/payload/model" "$ANDROID_AVD_HOME"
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
tiny=https://huggingface.co/Systran/faster-whisper-tiny/resolve/d90ca5fe260221311c53c58e660288d3deb8d356
for name in model.bin config.json vocabulary.txt tokenizer.json; do
    download "$tiny/$name" "$root/payload/model/$name"
done
(cd "$root/payload"; sha256sum --check --strict "$here/payload.sha256")
cd "$GITHUB_WORKSPACE"
[[ "$(git rev-parse HEAD:app)" = 7b0a5eda11a926ada16a66152a34c4e1842c0401 ]]
[[ "$(git rev-parse HEAD:scripts)" = 632235d51d221ece0b9a8dd67abd10a4d0d2ceb8 ]]
timeout 180 bash scripts/prepare-classic-ct2.sh
ct2="$GITHUB_WORKSPACE/third_party/ctranslate2"
timeout 75 git -C "$ct2" submodule update --init --depth=1 -- third_party/cpu_features
[[ "$(git -C "$ct2/third_party/cpu_features" rev-parse HEAD)" = 8a494eb1e158ec2050e5f699a504fbc9b896a43b ]]
mel="$GITHUB_WORKSPACE/app/src/main/cpp/classic_ct2"
timeout 620 bash "$here/build-android.sh" arm64-v8a "$ct2" "$mel" "$root/arm"
ndk="$sdk/ndk/27.2.12479018"
readelf="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-readelf"
"$readelf" -h "$root/arm/stage/studio_tiny_cpu_probe" | grep -E '^ +Machine:.*AArch64'
echo STUDIO_TINY_RUY_ARM64_LINK_ONLY_PASS
rm -rf -- "$root/arm"
timeout 620 bash "$here/build-android.sh" x86_64 "$ct2" "$mel" "$root/x86"
"$readelf" -h "$root/x86/stage/studio_tiny_cpu_probe" | grep -E '^ +Machine:.*(X86-64|x86-64)'
rm -rf -- "$root/x86/build" "$ct2" "$ndk"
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
    echo "Tiny RUY Android trial requires 10 GiB available after SDK setup; found ${available:-unknown} MiB." >&2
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
if ! timeout 1100 bash "$here/run-android.sh" "$root/x86/stage" "$root/payload" > "$root/probe.log" 2>&1; then
    echo 'Android x86 Tiny precision/cancellation failed; raw output withheld.' >&2
    exit 1
fi
for seconds in 31 93; do
    expected=$(((seconds+29)/30))
    for mode in 0 1; do
        [[ $(grep -Ec "^QA_RESULT $mode $seconds $expected [1-9][0-9]* 1$" "$root/probe.log") = 1 ]]
    done
done
grep -Fxq STUDIO_TINY_NATIVE_PRECISION_QA_PASS "$root/probe.log"
grep -E '^(QA_STATS [0-9]+ [0-9]+ -?[0-9]+|QA_RESULT [0-9]+ [0-9]+ [0-9]+ [0-9]+ 1)$' "$root/probe.log"
echo STUDIO_TINY_RUY_X86_ANDROID_PASS
