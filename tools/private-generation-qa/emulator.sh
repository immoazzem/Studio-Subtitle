#!/usr/bin/env bash
# Single isolated emulator. No model downloads or host/device permission changes.
set -euo pipefail
cd "$GITHUB_WORKSPACE"
qa_dir=tools/private-generation-qa
if [[ "${GITHUB_REF:-}" == "refs/heads/qa/rolling-terminal-intent" ]]; then
    qa_dir=tools/rolling-ownership-qa; qa_guard=epoch_preflight.py; qa_journey=epoch_journey.py; qa_timeout=2100
elif [[ "${GITHUB_REF:-}" == "refs/heads/qa/private-slot-lineage-guard" ]]; then
    qa_guard=slot_preflight.py; qa_journey=slot_journey.py; qa_timeout=1800
elif [[ "${GITHUB_REF:-}" == "refs/heads/qa/private-repeat-inventory-quote" ]]; then
    qa_guard=repeat_preflight.py; qa_journey=repeat_journey.py; qa_timeout=1800
elif [[ "${GITHUB_REF:-}" == "refs/heads/qa/private-retirement-linkfree" ]]; then
    qa_guard=linkfree_preflight.py; qa_journey=linkfree_journey.py; qa_timeout=1800
elif [[ "${GITHUB_REF:-}" == "refs/heads/qa/private-retirement-stage-witness" ]]; then
    qa_guard=stage_witness_preflight.py; qa_journey=stage_witness_journey.py; qa_timeout=1800
elif [[ "${GITHUB_REF:-}" == "refs/heads/qa/private-generation-retire" ]]; then
    qa_guard=retirement_preflight.py; qa_journey=retirement_journey.py; qa_timeout=1800
elif [[ "${GITHUB_REF:-}" == "refs/heads/qa/private-active-reader" ]]; then
    qa_guard=reader_preflight.py; qa_journey=reader_journey.py; qa_timeout=1800
else
    qa_guard=journey_preflight.py; qa_journey=journey.py; qa_timeout=1200
fi
python3 -B "$qa_dir/$qa_guard" source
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
    timeout 90 adb install "$RUNNER_TEMP/private-generation-debug.apk"
    timeout 90 adb install "$RUNNER_TEMP/private-generation-test.apk"
    timeout "$qa_timeout" python3 -B "$qa_dir/$qa_journey"
    exit
fi
image='system-images;android-35;google_apis;x86_64'
manager="$(find "$ANDROID_HOME/cmdline-tools" -type f -path '*/bin/sdkmanager' -print -quit)"
test -n "$manager"
export PATH="$(dirname "$manager"):$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
timeout 300 "$manager" emulator "$image" >/dev/null
export ANDROID_AVD_HOME="$RUNNER_TEMP/avds-generation"
mkdir "$ANDROID_AVD_HOME"
printf 'no\n' | timeout 120 avdmanager create avd -n pipeline -k "$image" --path "$ANDROID_AVD_HOME/pipeline.avd" --force
printf '\nhw.ramSize=3072\ndisk.dataPartition.size=8G\n' >> "$ANDROID_AVD_HOME/pipeline.avd/config.ini"
test -c /dev/kvm
test "$(timeout 10 adb devices | sed '1d' | sed '/^[[:space:]]*$/d' | wc -l)" -eq 0
launcher=("$ANDROID_HOME/emulator/emulator" -avd pipeline -port 5554 -no-window -no-audio -no-snapshot -no-boot-anim -partition-size 8192 -gpu swiftshader_indirect)
supervisor="$GITHUB_WORKSPACE/tools/model-pipeline-owned-qa/supervise.py"
scenario="$GITHUB_WORKSPACE/tools/private-generation-qa/emulator.sh"
identity=(--uid "$(id -u)" --gid "$(id -g)" --groups "$(id -G | tr ' ' ',')")
args=("$supervisor" "${identity[@]}" --scenario "$scenario" --log "$RUNNER_TEMP/generation-emulator.log" -- "${launcher[@]}")
if test -w /dev/kvm; then
    exec python3 -B "${args[@]}"
else
    # Root owns only launch and teardown. All adb/controller commands use original runner identity.
    exec sudo -n --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME,ANDROID_SDK_ROOT,HOME,GITHUB_ACTIONS,GITHUB_REPOSITORY,GITHUB_REF,GITHUB_EVENT_NAME,GITHUB_SERVER_URL,GITHUB_EVENT_PATH,GITHUB_SHA,GITHUB_WORKSPACE,RUNNER_TEMP python3 -B "${args[@]}"
fi
