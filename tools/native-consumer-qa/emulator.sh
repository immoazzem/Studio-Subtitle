#!/usr/bin/env bash
# One dedicated API35 emulator for the isolated public QA branch.
set -euo pipefail
cd "$GITHUB_WORKSPACE"
q=tools/native-consumer-qa
python3 -B "$q/observe.py" --guard
if [[ "${1:-}" == "--scenario" ]]; then
    export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
    export ANDROID_SERIAL=emulator-5554
    timeout 300 adb wait-for-device
    timeout 300 bash -c 'until timeout 10 adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
    test "$(timeout 10 adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
    test "$(timeout 10 adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
    test "$(timeout 10 adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ||
        test "$(timeout 10 adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
    test "$(timeout 10 adb devices | sed '1d' | sed '/^[[:space:]]*$/d')" = "$ANDROID_SERIAL"$'\tdevice'
    test -z "$(timeout 10 adb reverse --list)" && test -z "$(timeout 10 adb forward --list)"
    test -z "$(timeout 10 adb shell cmd package list packages com.studiosubtitle)"
    timeout 90 adb install "$RUNNER_TEMP/http-native-bridge-debug.apk"
    timeout 90 adb install "$RUNNER_TEMP/http-native-bridge-test.apk"
    timeout 1500 python3 -B "$q/observe.py" --scenario
    exit
fi
image='system-images;android-35;google_apis;x86_64'
manager="$(find "$ANDROID_HOME/cmdline-tools" -type f -path '*/bin/sdkmanager' -print -quit)"
test -n "$manager"
export PATH="$(dirname "$manager"):$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
timeout 300 "$manager" emulator "$image" >/dev/null
export ANDROID_AVD_HOME="$RUNNER_TEMP/avds-http-native-bridge"
mkdir "$ANDROID_AVD_HOME"
printf 'no\n' | timeout 120 avdmanager create avd -n pipeline -k "$image" --path "$ANDROID_AVD_HOME/pipeline.avd" --force
printf '\nhw.ramSize=3072\ndisk.dataPartition.size=8G\n' >> "$ANDROID_AVD_HOME/pipeline.avd/config.ini"
test -c /dev/kvm
test "$(timeout 10 adb devices | sed '1d' | sed '/^[[:space:]]*$/d' | wc -l)" -eq 0
launcher=("$ANDROID_HOME/emulator/emulator" -avd pipeline -port 5554 -no-window -no-audio -no-snapshot -no-boot-anim -partition-size 8192 -gpu swiftshader_indirect)
supervisor="$GITHUB_WORKSPACE/tools/model-pipeline-owned-qa/supervise.py"
scenario="$GITHUB_WORKSPACE/$q/emulator.sh"
identity=(--uid "$(id -u)" --gid "$(id -g)" --groups "$(id -G | tr ' ' ',')")
args=("$supervisor" "${identity[@]}" --scenario "$scenario" --log "$RUNNER_TEMP/http-native-bridge-emulator.log" -- "${launcher[@]}")
if test -w /dev/kvm; then
    exec python3 -B "${args[@]}"
else
    # Root owns only launch and teardown; every adb command runs as original runner UID.
    exec sudo -n --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME,ANDROID_SDK_ROOT,HOME,GITHUB_ACTIONS,GITHUB_REPOSITORY,GITHUB_REF,GITHUB_EVENT_NAME,GITHUB_SERVER_URL,GITHUB_EVENT_PATH,GITHUB_SHA,GITHUB_WORKSPACE,RUNNER_TEMP python3 -B "${args[@]}"
fi
