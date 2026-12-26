#!/usr/bin/env bash
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}:${GITHUB_REF:-}" == 'true:refs/heads/qa/model-repair-process-recovery' ]]
target=com.studiosubtitle
runner=com.studiosubtitle.test/androidx.test.runner.AndroidJUnitRunner
testclass=com.studiosubtitle.RepairProcessRecoveryJourneyTest
adb reverse tcp:37371 tcp:37371
server=''
current=''
diagnose(){
  echo "Driver failed at line $1 in case $current"
  if [[ -n "${dir:-}" ]]; then
    tail -40 "$dir/first.log" "$dir/server.log" "$dir/second.log" 2>/dev/null || true
    ls -l "$dir" || true
  fi
  adb shell pidof "$target" || true
  adb logcat -d -s StudioRepairDeathQA:I AndroidRuntime:E '*:S' | tail -45 || true
}
trap 'diagnose "$LINENO"' ERR
trap 'if [[ -n "$server" ]]; then kill "$server" 2>/dev/null || true; fi; adb reverse --remove tcp:37371 >/dev/null || true' EXIT
result=0
cases=(enqueue-gap speech-done translator-live speech-changed translator-valid speech-http translator-body enqueue-changed enqueue-http enqueue-removed before-enqueue)
if [[ "${REPAIR_QA_ONLY_PROBE:-}" == 1 ]]; then cases=(enqueue-removed before-enqueue); fi
for case in "${cases[@]}"; do
  current="$case"; echo "BEGIN $case"; dir="$RUNNER_TEMP/repair-death-$case"; mkdir -p "$dir"
  adb shell pm clear "$target" | grep -F Success
  adb logcat -c
  python3 tools/model-repair-process-qa/gate.py "$case" "$dir" >"$dir/server.log" 2>&1 & server=$!
  for n in {1..30}; do curl -fsS --noproxy '*' http://127.0.0.1:37371/qa-count >/dev/null 2>&1 && break; sleep .1; done
  adb shell am instrument -w -e repairDeathCase "$case" -e class "$testclass#startInEditorAndHoldForHostForceStop" "$runner" >"$dir/first.log" & first=$!
  oldpid=''
  for n in {1..80}; do
    oldpid="$(adb shell run-as "$target" cat cache/repair-qa-ready 2>/dev/null | tr -d '\r' || true)"
    [[ "$oldpid" =~ ^[0-9]+$ ]] && break
    kill -0 "$first" 2>/dev/null || break
    sleep 1
  done
  if [[ ! "$oldpid" =~ ^[0-9]+$ ]]; then
    cat "$dir/first.log" "$dir/server.log"; adb logcat -d -s StudioRepairDeathQA:I AndroidRuntime:E '*:S'
    adb shell am force-stop "$target"; wait "$first" || true
    echo "::error::No first-process checkpoint: $case"; result=1
  else
    pid="$(adb shell pidof "$target" | tr -d '\r ')"
    echo "WITNESS $case expectedPID=$oldpid actualPID=$pid"
    adb logcat -d -s StudioRepairDeathQA:I '*:S'
    test "$oldpid" = "$pid"
    adb shell am force-stop "$target"; wait "$first" || true
    echo "FORCE_STOP_COMPLETED $case"; tail -8 "$dir/first.log"
    if adb shell pidof "$target" | grep -q '[0-9]'; then echo 'Studio survived mandatory force-stop'; exit 1; fi
    if [[ "$case" == *-changed || "$case" == *-valid ]]; then
      # Android denies shell run-as writes to this scoped external directory. Do not grant
      # permissions or use root. A separate fixture PID uses normal app storage access, never
      # constructs Studio or its observer, then exits before transport completion/cold launch.
      adb shell am instrument -w -e repairDeathCase "$case" -e class "$testclass#independentlyRestoreScopedFileWithoutOpeningStudio" "$runner" | tee "$dir/writer.log"
      grep -Eq '^OK \(1 test\)' "$dir/writer.log"
      adb shell am force-stop "$target"
      if adb shell pidof "$target" | grep -q '[0-9]'; then echo 'Fixture writer did not exit'; exit 1; fi
    fi
    if [[ "$case" != translator-live && "$case" != before-enqueue ]]; then
      touch "$dir/release"
      # Prove the server finished the response while the app had no PID. A separate
      # cold process also checks the original DownloadManager row before launching the Activity.
      for n in {1..150}; do test -f "$dir/sent" && break; sleep .1; done
      if [[ -f "$dir/sent" ]]; then echo "HOST_SENT_WITH_NO_STUDIO_PID $case"; else
        echo "No complete response marker yet: $case; cold instrumentation will inspect OS state without starting the Studio worker."
        tail -15 "$dir/server.log"
      fi
    fi
    if adb shell pidof "$target" | grep -q '[0-9]'; then echo 'Studio unexpectedly restarted before cold-open'; exit 1; fi
    adb shell am instrument -w -e repairDeathCase "$case" -e class "$testclass#coldOpenAndCheckRepairAfterRealDeath" "$runner" | tee "$dir/second.log"
    adb logcat -d -s StudioRepairDeathQA:I '*:S' | tee "$dir/evidence.log"
    if ! grep -Eq '^OK \(1 test\)' "$dir/second.log" || ! grep -Fq "PASS $case " "$dir/evidence.log"; then
      echo "::error::Cold-recovery failed: $case"; result=1
    fi
  fi
  kill "$server";wait "$server" || true;server=''
done
exit "$result"
