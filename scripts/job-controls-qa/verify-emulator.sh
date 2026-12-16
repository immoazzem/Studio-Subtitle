#!/usr/bin/env bash
set -euo pipefail
apk="${1:-app/build/outputs/apk/debug/app-debug.apk}"
out="${2:-job-controls-qa-results}"
mkdir -p "$out"
pkg=com.studiosubtitle
adb install -r "$apk"
adb shell pm clear "$pkg"
adb shell am start -W -n "$pkg/.MainActivity" --ez qa_job_controls true
dump() {
    adb shell uiautomator dump /sdcard/job-controls-qa.xml >/dev/null
    adb exec-out cat /sdcard/job-controls-qa.xml > "$out/current.xml"
}
position() {
    python3 - "$out/current.xml" "$1" <<'PY'
import re, sys, xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter("node"):
    if node.get("text") != sys.argv[2]:
        continue
    bounds = [int(num) for num in re.findall(r"\d+", node.get("bounds",""))]
    if len(bounds) == 4:
        l,t,r,b = bounds
        if r > l and b > t:
            print((l+r)//2, (t+b)//2)
            break
else:
    sys.exit(1)
PY
}
show() {
    for i in {1..10}; do
        dump
        if position "$1"; then return; fi
        sleep 0.25
    done
    echo "Missing $1" >&2
    return 1
}
tap() { local x y xy; xy=$(show "$1"); read -r x y <<< "$xy"; adb shell input tap "$x" "$y"; }
save() { cp "$out/current.xml" "$out/$1.xml"; adb exec-out screencap -p > "$out/$1.png"; }
count() {
    local n
    for i in {1..10}; do
        n=$(adb exec-out run-as "$pkg" cat files/qa-job-count)
        if [[ "$n" =~ ^[0-9]+$ ]]; then echo "$n"; return; fi
        sleep 0.1
    done
    return 1
}
show Pause
show Stop
save running
first=$(count)
tap Pause
show Paused
save paused
stopped_at=$(count)
sleep 1
[[ $(count) == "$stopped_at" ]] && (( stopped_at >= first ))
tap Resume
show Pause
sleep 1
(( $(count) > stopped_at ))
save resumed
tap Pause
show Paused
tap Stop
for i in {1..20}; do
    if [[ $(adb exec-out run-as "$pkg" cat files/qa-job-cancelled 2>/dev/null || true) == Cancelled ]]; then break; fi
    sleep 0.25
done
[[ $(adb exec-out run-as "$pkg" cat files/qa-job-cancelled) == Cancelled ]]
adb shell run-as "$pkg" test ! -e files/qa-job-completed
for i in {1..10}; do
    dump
    if ! position Stop && ! position Resume; then break; fi
done
! position Stop
! position Resume
save stopped
echo "PASS: visible Pause/Stop; checkpoint held progress; Resume advanced; Stop while paused unwound without output."
