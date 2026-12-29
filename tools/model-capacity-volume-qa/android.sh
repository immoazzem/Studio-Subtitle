#!/usr/bin/env bash
# No ADB root/remount, SELinux alteration, shared-volume fill, installed app, permission
# grant, socket connection to an external service, or distributed binary. Console evidence only.
set -euo pipefail
[[ "$GITHUB_ACTIONS" == true && "$GITHUB_REPOSITORY" == immoazzem/Studio-Subtitle &&
   "$GITHUB_REF" == refs/heads/qa/model-capacity-volume && "$IS_PRIVATE" == false ]]
t="$RUNNER_TEMP/capacity-build"
[[ -d "$t/classes" && -x "$t/probe-android" ]]
img='system-images;android-35;google_apis;x86_64'
mgr=$(find "$ANDROID_HOME/cmdline-tools" -path '*/bin/sdkmanager' -type f -print -quit)
export PATH="$(dirname "$mgr"):$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
bt=$(find "$ANDROID_HOME/build-tools" -type f -name d8 | sort -V | tail -1)
api="$ANDROID_HOME/platforms/android-35/android.jar"
test -x "$bt"; test -s "$api"
jar --create --file "$t/classes.jar" -C "$t/classes" .
"$bt" --min-api 35 --lib "$api" --output "$t/fixture.jar" "$t/classes.jar"
unzip -t "$t/fixture.jar"; file "$t/probe-android"
# Use one standard, disposable emulator; never interact with arbitrary ADB devices.
"$mgr" 'emulator' "$img" >/dev/null
export ANDROID_AVD_HOME="$RUNNER_TEMP/capacity-avds"
mkdir "$ANDROID_AVD_HOME"
echo no | avdmanager create avd -n capacity -k "$img" --path "$ANDROID_AVD_HOME/capacity.avd"
test -c /dev/kvm
launch=("$ANDROID_HOME/emulator/emulator" -avd capacity -port 5588 -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect -memory 2560)
if ! test -w /dev/kvm; then launch=(sudo --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME,ANDROID_SDK_ROOT,HOME "${launch[@]}"); fi
"${launch[@]}" > "$RUNNER_TEMP/capacity-emulator.log" 2>&1 & runner=$!
dev=emulator-5588
a=(adb -s "$dev")
function finish { rc=$?; set +e; if ((rc)); then tail -25 "$RUNNER_TEMP/capacity-emulator.log"; fi; "${a[@]}" emu kill >/dev/null 2>&1; wait "$runner"; exit "$rc"; }
trap finish EXIT
timeout 300 "${a[@]}" wait-for-device
timeout 300 bash -c 'until adb -s emulator-5588 shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
prop(){ "${a[@]}" shell -T getprop "$1" | tr -d '\r'; }
[[ "$(prop ro.build.version.sdk)" == 35 && "$(prop ro.product.cpu.abi)" == x86_64 ]]
[[ "$(prop ro.boot.qemu)" == 1 || "$(prop ro.kernel.qemu)" == 1 ]]
[[ "$(prop ro.debuggable)" == 1 ]]
echo "GUEST sdk=$(prop ro.build.version.sdk) abi=$(prop ro.product.cpu.abi) SELinux=$("${a[@]}" shell getenforce) kernel=$("${a[@]}" shell uname -r)"
d=/data/local/tmp/studio-capacity-fixture
"${a[@]}" shell -T "mkdir '$d' && mkdir '$d/volume' && touch '$d/android-art'"
"${a[@]}" push "$t/probe-android" "$d/probe"
"${a[@]}" push "$t/fixture.jar" "$d/fixture.jar"
"${a[@]}" push "$t/journey.sh" "$d/journey.sh"
"${a[@]}" shell -T "chmod 0555 '$d/probe' && chmod 0444 '$d/fixture.jar' '$d/journey.sh'"
# Deny an ordinary guest /data directory before allowing the mount bootstrap; no probe may write there.
if out=$("${a[@]}" shell -T "cd '$d/volume' && '$d/probe' inspect" 2>&1); then echo 'Unqualified guest volume accepted'; exit 1; fi
grep -F 'not a dedicated tmpfs device' <<<"$out"
# su is used only on this disposable emulator to create one private namespace. The compiled
# bootstrap makes propagation private then drops supplementary groups and UID/GID to 2000.
# If this image does not permit this, leave the Android gate red without trying another device.
"${a[@]}" shell -T su 0 "$d/probe" mount "$d/volume" "$d/journey.sh" | tee "$RUNNER_TEMP/android-capacity.log"
grep -F 'CAPACITY_JOURNEY_COMPLETE phases=10' "$RUNNER_TEMP/android-capacity.log"
grep -F 'KERNEL_WRITE errno=28 ENOSPC bytes=524288 capacity=8388608' "$RUNNER_TEMP/android-capacity.log"
test -z "$("${a[@]}" shell -T ls -A "$d/volume")"
echo "OUTSIDE-MOUNT empty guest staging directory; SELinux=$("${a[@]}" shell getenforce)"
