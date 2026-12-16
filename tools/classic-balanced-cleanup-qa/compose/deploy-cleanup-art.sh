#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
root="$(mktemp -d "${RUNNER_TEMP:?}/studio-classic-cleanup-art.XXXXXXXX")"
sdk="${ANDROID_HOME:?}"
sdkmanager="$sdk/cmdline-tools/latest/bin/sdkmanager"
adb="$sdk/platform-tools/adb"
emulator="$sdk/emulator/emulator"
avd=studio_classic_cleanup_art_x86
image='system-images;android-35;google_apis;x86_64'
main=com.studiosubtitle.FullProbeKt
upstream="${GITHUB_WORKSPACE:?}/.classic-cleanup-upstream"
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
mkdir -p "$root"/{jars,stage,dex} "$ANDROID_AVD_HOME"
test "$(git -C "$upstream" rev-parse HEAD)" = 18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c

# Isolate Python dependencies of the original, offline-injected oracle.
if ! timeout 180 python3 -m venv "$root/py" > "$root/python.log" 2>&1 ||
   ! timeout 180 "$root/py/bin/python" -m pip install --no-input --disable-pip-version-check \
       'pysrt==1.1.2' 'srt==3.5.3' 'requests==2.32.5' 'regex==2025.11.3' \
       'jsonschema==4.25.1' 'pydantic==2.12.5' 'numpy==2.2.6' > "$root/pip.log" 2>&1; then
    echo 'Classic cleanup isolated Python dependency installation failed.' >&2
    exit 1
fi
export PATH="$root/py/bin:$PATH"

# The oracle adapter must yield src/*.kt, input.txt, and expected.txt.
# All protocol artifacts/logs stay in this job's private temporary directory.
if ! timeout 420 bash "$here/prepare-oracle.sh" "$upstream" "$root/fixtures" > "$root/oracle.log" 2>&1; then
    echo 'Classic cleanup offline oracle or fixture preparation failed (raw diagnostics withheld).' >&2
    "$root/py/bin/python" -c 'import pathlib,re,sys; t=pathlib.Path(sys.argv[1]).read_text(errors="replace"); print("Oracle exception classes: " + ", ".join(sorted(set(re.findall(r"(?m)^([A-Za-z][A-Za-z0-9_]*(?:Error|Exception))(?::|$)",t))))); print("Missing known dependency: " + ", ".join(m for m in ("numpy","pydantic","jsonschema","pysrt","srt","requests","regex","colorama","yaml","stable_whisper") if f"No module named {chr(39)}{m}{chr(39)}" in t))' "$root/oracle.log" >&2
    exit 1
fi
shopt -s nullglob
sources=("$root/fixtures"/src/*.kt)
(( ${#sources[@]} == 9 ))
for candidate in "${sources[@]}" "$root/fixtures/input.txt" "$root/fixtures/expected.txt"; do
    [[ -f "$candidate" && ! -L "$candidate" && -s "$candidate" ]]
    (( $(stat -c %s "$candidate") <= 16777216 ))
done
[[ "$(wc -l < "$root/fixtures/expected.txt")" = 4751 ]]
expected_digest=bb4883b09bbc409046a289c20d2c597683895cd9f96c30c7666c9e53f90568a6
[[ "$(sha256sum "$root/fixtures/expected.txt" | awk '{print $1}')" = "$expected_digest" ]]
cp "$root/fixtures/input.txt" "$root/stage/input.txt"

[[ "${GITHUB_ACTIONS:-}" = true && "${RUNNER_ENVIRONMENT:-}" = github-hosted ]]
sudo rm -rf -- /usr/share/dotnet /usr/local/lib/ghc /opt/ghc
set +o pipefail
yes | "$sdkmanager" --licenses >/dev/null
set -o pipefail
timeout 460 "$sdkmanager" --install platform-tools emulator 'platforms;android-35' 'build-tools;35.0.0' "$image"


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
stdlib="$root/jars/kotlin-stdlib-2.0.21.jar"
androidjar="$sdk/platforms/android-35/android.jar"
if ! timeout 120 java -cp "$root/jars/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
    -no-stdlib -no-reflect -jvm-target 17 -classpath "$stdlib:$androidjar" -d "$root/code.jar" \
    "${sources[@]}" > "$root/compiler.log" 2>&1; then
    echo 'Classic cleanup Kotlin probe failed to compile (raw diagnostics withheld).' >&2; exit 1
fi
if ! timeout 120 java -cp "$root/code.jar:$stdlib" "$main" < "$root/stage/input.txt" \
    > "$root/jvm.out" 2> "$root/jvm.log"; then
    echo 'Classic cleanup JVM probe execution failed (raw diagnostics withheld).' >&2; exit 1
fi
cmp -s "$root/fixtures/expected.txt" "$root/jvm.out" || { echo 'Classic cleanup JVM/oracle mismatch.' >&2; exit 1; }
if ! timeout 120 "$sdk/build-tools/35.0.0/d8" --min-api 28 --lib "$androidjar" --output "$root/dex" \
    "$root/code.jar" "$stdlib" > "$root/d8.log" 2>&1; then
    echo 'Classic cleanup D8 conversion failed (raw diagnostics withheld).' >&2; exit 1
fi
(cd "$root/dex"; zip -q "$root/stage/qa.jar" classes*.dex)
rm -rf -- "$root/jars"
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
    echo "Classic cleanup ART trial requires 10 GiB available after SDK setup; found ${available:-unknown} MiB." >&2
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
    echo "Classic cleanup QA emulator did not boot before timeout." >&2
    exit 1
fi
remote=/data/local/tmp/studio-classic-cleanup-art
timeout 25 "$adb" -s "$ANDROID_SERIAL" shell mkdir "$remote"
timeout 90 "$adb" -s "$ANDROID_SERIAL" push "$root/stage/." "$remote/" >/dev/null
for item in input.txt qa.jar; do
    local_hash="$(sha256sum "$root/stage/$item" | awk '{print $1}')"
    remote_hash="$(timeout 15 "$adb" -s "$ANDROID_SERIAL" shell -T "sha256sum $remote/$item" | awk '{print $1}')"
    [[ "$local_hash" = "$remote_hash" ]]
done
if ! timeout 180 "$adb" -s "$ANDROID_SERIAL" shell -T \
    "export CLASSPATH=$remote/qa.jar; /system/bin/app_process64 /system/bin $main < $remote/input.txt" \
    > "$root/android.out" 2> "$root/android.log"; then
    echo 'Classic cleanup Android probe execution failed (raw diagnostics withheld).' >&2; exit 1
fi
cmp -s "$root/fixtures/expected.txt" "$root/android.out" || { echo 'Classic cleanup Android/oracle mismatch.' >&2; exit 1; }
[[ "$(timeout 15 "$adb" -s "$ANDROID_SERIAL" shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64 ]]
[[ "$(timeout 15 "$adb" -s "$ANDROID_SERIAL" shell getprop ro.build.version.sdk | tr -d '\r')" = 35 ]]
printf 'CLASSIC_CLEANUP_ART_PASS api=35 abi=x86_64 bytes=%s lines=%s sha256=%s\n' \
    "$(wc -c < "$root/android.out")" "$(wc -l < "$root/android.out")" "$(sha256sum "$root/android.out" | awk '{print $1}')"
