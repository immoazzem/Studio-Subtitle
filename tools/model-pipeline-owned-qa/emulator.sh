#!/usr/bin/env bash
# Single isolated emulator. No changes to host/device permissions, no model files.
set -euo pipefail
cd "$GITHUB_WORKSPACE"
python3 -B tools/model-pipeline-owned-qa/preflight.py source
cd "$RUNNER_TEMP/studio-pipeline-disposable"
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
if test -w /dev/kvm; then
    "${launcher[@]}" > "$RUNNER_TEMP/pipeline-emulator.log" 2>&1 &
else
    sudo --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME,ANDROID_SDK_ROOT,HOME "${launcher[@]}" > "$RUNNER_TEMP/pipeline-emulator.log" 2>&1 &
fi
launcher_pid=$!
export ANDROID_SERIAL=emulator-5554
cleanup() {
    local result=$? kill_result=0 launcher_result=0
    trap - EXIT
    set +e
    echo "Cleaning up emulator $ANDROID_SERIAL (job result=$result, launcher PID=$launcher_pid)"
    timeout 10 adb logcat -d -s PipelineOwnedQA:I OwnedFixtureQA:I TestRunner:E AndroidRuntime:E || true
    timeout 20 adb emu kill
    kill_result=$?
    echo "adb emu kill exit=$kill_result"
    # adb emu kill success does not establish launcher exit: independent bounded observation.
    deadline=$((SECONDS+40))
    while kill -0 "$launcher_pid" 2>/dev/null && (( SECONDS < deadline )); do
        sleep 1
    done
    if kill -0 "$launcher_pid" 2>/dev/null; then
        echo 'Emulator launcher did not exit within 40s after adb emu kill.'
        launcher_result=124
        timeout 5 sudo kill -TERM "$launcher_pid" 2>/dev/null || true
        deadline=$((SECONDS+10))
        while kill -0 "$launcher_pid" 2>/dev/null && (( SECONDS < deadline )); do sleep 1; done
        if kill -0 "$launcher_pid" 2>/dev/null; then
            timeout 5 sudo kill -KILL "$launcher_pid" 2>/dev/null || true
        fi
    else
        wait "$launcher_pid"; launcher_result=$?
    fi
    echo "Emulator launcher exit=$launcher_result"
    tail -35 "$RUNNER_TEMP/pipeline-emulator.log" || true
    if (( result == 0 && (kill_result != 0 || launcher_result != 0) )); then result=1; fi
    exit "$result"
}
trap cleanup EXIT
timeout 300 adb wait-for-device
timeout 300 bash -c 'until timeout 10 adb shell getprop sys.boot_completed | tr -d "\r" | grep -qx 1; do sleep 2; done'
test "$(timeout 10 adb shell getprop ro.build.version.sdk | tr -d '\r')" = 35
test "$(timeout 10 adb shell getprop ro.product.cpu.abi | tr -d '\r')" = x86_64
test "$(timeout 10 adb shell getprop ro.boot.qemu | tr -d '\r')" = 1 ||
    test "$(timeout 10 adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
echo "Fresh emulator API35 x86_64 serial=$ANDROID_SERIAL"
# Never expose dead safety-port 37371. Assert both forwards/reverses do not exist.
if timeout 10 adb reverse --list | grep -q '37371'; then echo 'Unexpected legacy safety-port reverse'; exit 1; fi
if timeout 10 adb forward --list | grep -q '37371'; then echo 'Unexpected legacy safety-port forward'; exit 1; fi
timeout 90 adb install "$RUNNER_TEMP/fixture-null-baseline.apk"
timeout 90 adb install app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Expected red must be the same test's exact missing-selection assertion before any download tap.
timeout 120 python3 -B tools/model-pipeline-owned-qa/run.py --baseline
timeout 90 adb install -r app/build/outputs/apk/debug/app-debug.apk
# Run the same APK of tests against the candidate, never reinstall the test APK.
test "$(timeout 20 adb shell pm clear com.studiosubtitle | tr -d '\r')" = Success
timeout 900 python3 -B tools/model-pipeline-owned-qa/run.py
