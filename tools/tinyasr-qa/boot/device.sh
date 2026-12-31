#!/usr/bin/env bash
# Boot only. No changes to permissions, groups, app, or accounts.
set -euo pipefail
PYTHONPATH=tools/tinyasr-qa python3 -B -c 'from roundtrip_prepare import guard; guard()'
export ANDROID_AVD_HOME="$RUNNER_TEMP/tinyasr-roundtrip-avds" ANDROID_SERIAL=emulator-5554
emu="$ANDROID_HOME/emulator/emulator"
adb="$ANDROID_HOME/platform-tools/adb"
work="$(mktemp -d "$RUNNER_TEMP/boot-witness.XXXXXX")"
# Bound and sanitize diagnostic excerpts before they leave this disposable runner.
excerpt() {
  python3 -B tools/tinyasr-qa/boot/excerpt.py "$1"
}
stage=initial
pid=
start=$SECONDS
mark() { printf 'WITNESS +%ss %s\n' "$((SECONDS-start))" "$*"; }
finish() {
  local status=$?
  trap - EXIT; set +e
  mark "final-stage=$stage status=$status"
  if [[ -n "$pid" ]]; then
    if kill -0 "$pid" 2>/dev/null; then mark "launcher-pid=$pid alive-before-cleanup"; else
      wait "$pid"; mark "launcher-pid=$pid exited-before-cleanup rc=$?"; fi
  fi
  for f in accel avd stdout stderr; do
    if [[ -f "$work/$f" ]]; then mark "sanitized-tail=$f"; excerpt "$work/$f"; fi
  done
  if [[ -n "$pid" ]] && kill -0 "$pid" 2>/dev/null; then
    timeout 6 "$adb" -s "$ANDROID_SERIAL" emu kill >/dev/null 2>&1
    kill "$pid" 2>/dev/null
    # Disposable job teardown handles any lingering child; never wait indefinitely.
  fi
  exit "$status"
}
trap finish EXIT
test -x "$emu" && test -x "$adb"
stage=versions
mark "runner-os=$RUNNER_OS arch=$RUNNER_ARCH image=${ImageOS:-unspecified} image-version=${ImageVersion:-unspecified} kernel=$(uname -r)"
# Runner version is also printed in GitHub's Set up job log.
worker=$(pgrep -xo Runner.Worker || true)
if [[ -n "$worker" ]]; then
  exe=$(readlink -f "/proc/$worker/exe" || true)
  if [[ -x "${exe%/*}/Runner.Listener" ]]; then
    timeout 10 "${exe%/*}/Runner.Listener" --version >"$work/runner-version" 2>&1 || true
    grep -E '^[0-9]+\.[0-9]+\.[0-9]+$' "$work/runner-version" || true
  fi
fi
timeout 15 "$emu" -version >"$work/emuv" 2>&1
grep -m1 -E 'Android emulator version' "$work/emuv" | cut -c1-180
timeout 15 "$adb" version >"$work/adbv"
grep -E '^Android Debug Bridge version|^Version ' "$work/adbv"
stage=route
[[ -c /dev/kvm ]]
mark "caller euid=$(id -u) egid=$(id -g) groups=$(id -G); node owner/group/mode=$(stat -c '%u:%g:%a' /dev/kvm)"
route=direct; launch=()
if [[ ! -r /dev/kvm || ! -w /dev/kvm ]]; then
  test "$(stat -c %G /dev/kvm)" = kvm
  route=same-user-primary-kvm
  launch=(sudo -n --preserve-env=ANDROID_HOME,ANDROID_AVD_HOME -u "$(id -un)" -g kvm --)
fi
mark "selected-route=$route"
timeout 15 "${launch[@]}" bash -c 'set -eu; r=no; w=no; [[ -r /dev/kvm ]] && r=yes; [[ -w /dev/kvm ]] && w=yes; printf "route euid=%s egid=%s groups=%s kvm-read=%s kvm-write=%s\n" "$(id -u)" "$(id -g)" "$(id -G)" "$r" "$w"; test "$(id -u)" = "$1"; test "$(id -u)" != 0' _ "$(id -u)"
stage=accel
mark "accel-check begin route=$route limit=25s"
rc=0; timeout 25 "${launch[@]}" "$emu" -accel-check >"$work/accel" 2>&1 || rc=$?
mark "accel-check command-rc=$rc"
# -accel-check reports its separate assessment as a numeric line after accel:.
if (( rc != 0 )) || ! awk '/^accel:[[:space:]]*$/ {if(getline && $0 ~ /^0[[:space:]]*$/) ok=1} END {exit !ok}' "$work/accel"; then
  mark "acceleration not verified; no launch"; exit 36
fi
stage=avd; mark "avd-create begin limit=120s"
mkdir "$ANDROID_AVD_HOME"
timeout 120 avdmanager create avd -n tinyasr-roundtrip -k 'system-images;android-35;google_apis;x86_64' --force >"$work/avd" 2>&1 <<< no
test -s "$ANDROID_AVD_HOME/tinyasr-roundtrip.ini"
mark "avd-create complete"
stage=adb-server; timeout 15 "$adb" start-server >/dev/null
initial=$(timeout 8 "$adb" devices)
test -z "$(sed '1d;/^[[:space:]]*$/d' <<< "$initial")"
stage=launch; mark "launch begin route=$route"
"${launch[@]}" "$emu" -avd tinyasr-roundtrip -port 5554 -no-window -no-audio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -memory 3072 -partition-size 8192 >"$work/stdout" 2>"$work/stderr" &
pid=$!; mark "launcher-pid=$pid"
alive() { if ! kill -0 "$pid" 2>/dev/null; then mark "launcher died during $stage"; exit 37; fi; }
state() {
  local listing
  if ! listing=$(timeout 5 "$adb" devices 2>/dev/null); then echo query-error; return; fi
  awk -v target="$ANDROID_SERIAL" '$1==target {found=1; if ($2 ~ /^(device|offline|unauthorized|bootloader|recovery)$/) print $2; else print "other"} END {if (!found) print "absent"}' <<< "$listing"
}
for stage in serial transport boot-property; do
  deadline=$((SECONDS+240)); previous=; heartbeat=$SECONDS
  mark "begin stage=$stage limit=240s"
  while (( SECONDS < deadline )); do
    alive; s=$(state); p=not-read
    if [[ "$stage" = boot-property && "$s" = device ]]; then
      p=$(timeout 5 "$adb" -s "$ANDROID_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') || p=query-error
      case "$p" in 0|1|query-error) ;; '') p=empty;; *) p=other;; esac
    fi
    if [[ "$s/$p" != "$previous" ]] || (( SECONDS>=heartbeat )); then
      mark "stage=$stage launcher=alive serial=$ANDROID_SERIAL adb=$s sys.boot_completed=$p"
      previous="$s/$p"; heartbeat=$((SECONDS+20))
    fi
    if [[ "$stage" = serial && "$s" != absent && "$s" != query-error ]] ||
       [[ "$stage" = transport && "$s" = device ]] ||
       [[ "$stage" = boot-property && "$s/$p" = device/1 ]]; then break; fi
    sleep 2
  done
  if (( SECONDS>=deadline )); then mark "timeout stage=$stage"; exit 124; fi
  mark "complete stage=$stage"
done
stage=identity
prop() { timeout 8 "$adb" -s "$ANDROID_SERIAL" shell getprop "$1" | tr -d '\r'; }
test "$(prop ro.build.version.sdk)" = 35 && test "$(prop ro.product.cpu.abi)" = x86_64 || exit 38
if [[ "$(prop ro.boot.qemu)" != 1 ]]; then test "$(prop ro.kernel.qemu)" = 1; fi
stage=complete; mark "API=35 ABI=x86_64 qemu=1; boot-only: no app installed or data read"
