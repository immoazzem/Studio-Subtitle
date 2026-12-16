#!/usr/bin/env bash
set -Eeuo pipefail
qa=$(cd "$(dirname "$0")" && pwd)
out="${1:-classic-preview-qa-results}"
mkdir -p "$out"
pkg=com.studiosubtitle
trap 'code=$?; echo "QA failed at line $LINENO: $BASH_COMMAND (exit $code)" >&2; adb exec-out screencap -p > "$out/failure.png" || true; exit "$code"' ERR
apk=app/build/outputs/apk/debug/app-debug.apk
adb install -r "$apk"
adb shell pm clear "$pkg"
adb shell 'mkdir -p /sdcard/Download; rm -f /sdcard/Download/complete-ja.ja.srt'
adb shell pm grant "$pkg" android.permission.POST_NOTIFICATIONS
echo "8bedcf9b6fb0144aaea174a75eccd09876065dec20df4fe7f6c5542aaf36e5ab  $qa/complete-ja.wav" | sha256sum -c
echo "f0c8b38ca84edb8337b4402fc1022739bbb16fa2d878a2f48eb0b8941e22d8f6  $qa/partial-ja.wav" | sha256sum -c
for file in complete-ja.wav partial-ja.wav; do
    adb push "$qa/$file" "/sdcard/Download/$file"
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Download/$file"
done
revision=d90ca5fe260221311c53c58e660288d3deb8d356
cache="files/classic-preview-models/classic-ct2-tiny-$revision"
models=$(mktemp -d)
adb shell run-as "$pkg" mkdir -p "$cache"
while read -r file size hash; do
    curl --fail --silent --show-error --location --retry 3 --max-time 150 \
        "https://huggingface.co/Systran/faster-whisper-tiny/resolve/$revision/$file" -o "$models/$file"
    test "$(wc -c < "$models/$file")" -eq "$size"
    echo "$hash  $models/$file" | sha256sum -c
    adb push "$models/$file" "/data/local/tmp/qa-ct2-$file"
    adb shell "run-as $pkg cp /data/local/tmp/qa-ct2-$file $cache/$file"
    adb shell rm "/data/local/tmp/qa-ct2-$file"
    device_hash=$(adb exec-out run-as "$pkg" sha256sum "$cache/$file" | awk '{print $1}')
    test "$device_hash" = "$hash"
done <<'MODELS'
config.json 2249 a73a28cdfe1c43ccc7202fa333d1f89c202477271407ae9a7f19afa52039cac8
model.bin 75538270 dcb76c6586fc06cbdac6dd21f14cfd129cc4cdd9dce19bf4ffa62e59cbe6e6d1
tokenizer.json 2203239 fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab
vocabulary.txt 459861 34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913
MODELS
rm -rf "$models"
echo "Pinned model seeded and verified; production cold-download path is out of scope."
record_settings() {
    adb exec-out run-as "$pkg" cat shared_prefs/studio_engine.xml 2>/dev/null || true
}
record_settings > "$out/settings-before.xml"
adb shell am start -W -n "$pkg/.MainActivity"
dump() {
    adb shell rm -f /sdcard/studio-classic-qa.xml
    adb shell uiautomator dump /sdcard/studio-classic-qa.xml >/dev/null 2>&1 || return 1
    adb exec-out cat /sdcard/studio-classic-qa.xml > "$out/current.xml" || return 1
    grep -q '<hierarchy' "$out/current.xml"
}
locate() {
    python3 - "$out/current.xml" "$1" <<'PY'
from xml.etree import ElementTree as ET
import re,sys
p=re.compile(sys.argv[2],re.I|re.S)
for node in ET.parse(sys.argv[1]).iter("node"):
    if node.get('enabled')=='false': continue
    if not any(p.search(node.get(k,'')) for k in ('text','content-desc','resource-id')): continue
    b=[int(i) for i in re.findall(r'\d+',node.get('bounds',''))]
    if len(b)==4 and b[2]>b[0] and b[3]>b[1]:
        print((b[0]+b[2])//2,(b[1]+b[3])//2); break
else: sys.exit(1)
PY
}
wait_ui() {
    for i in {1..20}; do
        if dump && locate "$1"; then return; fi
        sleep .4
    done
    echo "Expected UI not found: $1" >&2
    return 1
}
tap() { local x y xy; xy=$(wait_ui "$1"); read -r x y <<< "$xy"; adb shell input tap "$x" "$y"; }
save() { cp "$out/current.xml" "$out/$1.xml"; adb exec-out screencap -p > "$out/$1.png"; }
drawer='Show roots|Open navigation drawer|Show folders'
download_dir() {
    wait_ui "^Downloads$|$drawer" >/dev/null
    if locate '^Downloads$' >/dev/null; then return; fi
    tap "$drawer"
    tap '^Downloads$'
}
scroll_to() {
    for i in {1..5}; do
        if dump && locate "$1" >/dev/null; then return; fi
        adb shell input swipe 460 1500 460 690 380
        sleep .3
    done
    wait_ui "$1"
}
import_preview() {
    local name="$1"
    tap '^Import audio$'
    wait_ui "^$name$|$drawer|^Downloads$" >/dev/null
    if ! locate "^$name$" >/dev/null; then download_dir; fi
    tap "^$name$"
    wait_ui '^Choose an audio track$'
    tap '^Track 1'
    scroll_to '^Try Classic preview$'
    tap '^Try Classic preview$'
    tap '^Run preview$'
}
files_private() {
    adb exec-out "run-as $pkg sh -c '$1'"
}
import_preview 'partial-ja\.wav'
wait_ui 'without complete timing.*No subtitles were saved'
save partial
[[ -z $(files_private 'find files/studio/projects -name "*.cues" -o -name "*.raw-ja.srt"') ]]
[[ -n $(files_private 'find files/studio/audio -name "*.wav"') ]]
echo "Partial window confirmed; no cue/raw tracks were committed."
adb shell input keyevent KEYCODE_BACK
wait_ui '^Import audio$'
import_preview 'complete-ja\.wav'
for i in {1..50}; do
    files_private 'cat files/studio/projects/*.cues 2>/dev/null || true' > "$out/complete-cues.json"
    if [[ -s "$out/complete-cues.json" ]]; then break; fi
    sleep .5
done
if ! python3 - "$out/complete-cues.json" <<'PY'
import json,sys
cues=json.load(open(sys.argv[1]))
assert cues == [{"start":0,"end":4000,"text":"比較多に実際に大学に新学シャースとなります"}],cues
print("Production native cue matched exact measured timing and output:",cues)
PY
then
    adb logcat -d -t 600 > "$out/native-diagnostic.log"
    exit 1
fi
wait_ui '^Export$'
tap '^Export$'
wait_ui 'EXPORT & DELIVERY'
# locate() ignores disabled controls; the app enables Save file only when
# the SRT is prepared. The size label above it can be scrolled off-screen.
scroll_to '^Save filetap '^Save$'
for i in {1..30}; do
    if adb shell test -s /sdcard/Download/complete-ja.ja.srt; then break; fi
    sleep .4
done
adb pull /sdcard/Download/complete-ja.ja.srt "$out/complete-ja.ja.srt"
python3 - "$out/complete-ja.ja.srt" <<'PY'
from pathlib import Path
import sys
assert Path(sys.argv[1]).read_text().strip().splitlines()==[
 "1","00:00:00,000 --> 00:00:04,000","比較多に実際に大学に新学シャースとなります"]
PY
wait_ui 'EXPORT & DELIVERY|SRT exported'
save exported
record_settings > "$out/settings-after.xml"
cmp "$out/settings-before.xml" "$out/settings-after.xml"
[[ -z $(files_private 'find files/studio/projects -name "*.raw-ja.srt"') ]]
echo "PASS: production CT2 tests partial without artifacts, complete cue persisted, actual SAF export exact, default engine prefs unchanged."

tap '^Save filetap '^Save$'
for i in {1..30}; do
    if adb shell test -s /sdcard/Download/complete-ja.ja.srt; then break; fi
    sleep .4
done
adb pull /sdcard/Download/complete-ja.ja.srt "$out/complete-ja.ja.srt"
python3 - "$out/complete-ja.ja.srt" <<'PY'
from pathlib import Path
import sys
assert Path(sys.argv[1]).read_text().strip().splitlines()==[
 "1","00:00:00,000 --> 00:00:04,000","比較多に実際に大学に新学シャースとなります"]
PY
wait_ui 'EXPORT & DELIVERY|SRT exported'
save exported
record_settings > "$out/settings-after.xml"
cmp "$out/settings-before.xml" "$out/settings-after.xml"
[[ -z $(files_private 'find files/studio/projects -name "*.raw-ja.srt"') ]]
echo "PASS: production CT2 tests partial without artifacts, complete cue persisted, actual SAF export exact, default engine prefs unchanged."

# Prove the actual Android create-document screen opens before navigating it.
wait_ui "^Save$|$drawer" >/dev/null
download_dir
tap '^Save$'
for i in {1..30}; do
    if adb shell test -s /sdcard/Download/complete-ja.ja.srt; then break; fi
    sleep .4
done
adb pull /sdcard/Download/complete-ja.ja.srt "$out/complete-ja.ja.srt"
python3 - "$out/complete-ja.ja.srt" <<'PY'
from pathlib import Path
import sys
assert Path(sys.argv[1]).read_text().strip().splitlines()==[
 "1","00:00:00,000 --> 00:00:04,000","比較多に実際に大学に新学シャースとなります"]
PY
wait_ui 'EXPORT & DELIVERY|SRT exported'
save exported
record_settings > "$out/settings-after.xml"
cmp "$out/settings-before.xml" "$out/settings-after.xml"
[[ -z $(files_private 'find files/studio/projects -name "*.raw-ja.srt"') ]]
echo "PASS: production CT2 tests partial without artifacts, complete cue persisted, actual SAF export exact, default engine prefs unchanged."
