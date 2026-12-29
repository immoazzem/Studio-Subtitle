#!/usr/bin/env bash
# Single isolated emulator. No changes to host/device permissions, no model files.
set -euo pipefail
cd "$GITHUB_WORKSPACE"
cd "$RUNNER_TEMP/studio-pipeline-disposable"
if [[ "${1:-}" == "--scenario" ]]; then
    (cd "$GITHUB_WORKSPACE" && python3 -B tools/model-pipeline-owned-qa/preflight.py source)
    export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
    export ANDROID_SERIAL=emulator-5554
    timeout 300 adb wait-for-device
    timeout 300 bash -c 'until timeout 10 adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
    test "$(timeout 10 adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
    test "$(timeout 10 adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
    test "$(timeout 10 adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ||
        test "$(timeout 10 adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
    test "$(timeout 10 adb devices | sed '1d' | sed '/^[[:space:]]*$/d')" = "$ANDROID_SERIAL"$'\tdevice'
    echo "Fresh emulator API35 x86_64 serial=$ANDROID_SERIAL"
    # Never expose dead safety-port 37371. Assert both forwards/reverses do not exist.
    reverse="$(timeout 10 adb reverse --list)"
    forward="$(timeout 10 adb forward --list)"
    if grep -q '37371' <<<"$reverse"; then echo 'Unexpected legacy safety-port reverse'; exit 1; fi
    if grep -q '37371' <<<"$forward"; then echo 'Unexpected legacy safety-port forward'; exit 1; fi
    timeout 90 adb install "$RUNNER_TEMP/fixture-null-baseline.apk"
    timeout 90 adb install "$RUNNER_TEMP/fixture-tests.apk"
    # Expected red must be the same test's exact missing-selection assertion before any download tap.
    timeout 120 python3 -B tools/model-pipeline-owned-qa/run.py --baseline
    timeout 90 adb install -r "$RUNNER_TEMP/fixture-prior-worker.apk"
    test "$(timeout 20 adb shell pm clear com.studiosubtitle | tr -d '\r')" = Success
    timeout 300 python3 -B tools/model-pipeline-owned-qa/run.py --repeat-baseline
    timeout 90 adb install -r "$RUNNER_TEMP/fixture-candidate.apk"
    # Run the same APK of tests against the candidate, never reinstall the test APK.
    test "$(timeout 20 adb shell pm clear com.studiosubtitle | tr -d '\r')" = Success
    timeout 1200 python3 -B tools/model-pipeline-owned-qa/run.py
    exit
fi
(cd "$GITHUB_WORKSPACE" && python3 -B tools/model-pipeline-owned-qa/preflight.py source)
image='system-images;android-35;google_apis;x86_64'
manager="$(find "$ANDROID_HOME/cmdline-tools" -type f -path '*/bin/sdkmanager' -print -quit)"
test -n "$manager"
export PATH="$(dirname "$manager"):$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
timeout 300 "$manager" emulator "$image" >/dev/null
export ANDROID_AVD_HOME="$RUNNER_TEMP/avds-owned-pipeline"
mkdir "$ANDROID_AVD_HOME"
printf 'no\n' | timeout 120 avdmanager create avd -n pipeline -k "$image" --path "$ANDROID_AVD_HOME/pipeline.avd" --force
printf '\nhw.ramSize=3072\ndisk.dataPartition.size=8G\n' >> "$ANDROID_AVD_HOME/pipeline.avd/config.ini"
test -c /dev/kvm
# Never touch an existing device, even on this ephemeral Actions runner.
timeout 10 adb devices
test "$(timeout 10 adb devices | sed '1d' | sed '/^[[:space:]]*$/d' | wc -l)" -eq 0
launcher=("$ANDROID_HOME/emulator/emulator" -avd pipeline -port 5554 -no-window -no-audio -no-snapshot -no-boot-anim -partition-size 8192 -gpu swiftshader_indirect)
supervisor="$GITHUB_WORKSPACE/tools/model-pipeline-owned-qa/supervise.py"
scenario="$GITHUB_WORKSPACE/tools/model-pipeline-owned-qa/emulator.sh"
identity=(--uid "$(id -u)" --gid "$(id -g)" --groups "$(id -G | tr ' ' ',')")
args=("$supervisor" "${identity[@]}" --scenario "$scenario" --log "$RUNNER_TEMP/pipeline-emulator.log" -- "${launcher[@]}")
if test -w /dev/kvm; then
    exec python3 -B "${args[@]}"
else
    # Root only owns the emulator launch and signals. Every adb and scenario command
    # runs with the original runner uid/gid/groups; no runner permissions change.
    exec sudo -n --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME,ANDROID_SDK_ROOT,HOME,GITHUB_ACTIONS,GITHUB_REPOSITORY,GITHUB_REF,GITHUB_EVENT_NAME,GITHUB_SERVER_URL,GITHUB_EVENT_PATH,GITHUB_SHA,GITHUB_WORKSPACE,RUNNER_TEMP python3 -B "${args[@]}"
fi
