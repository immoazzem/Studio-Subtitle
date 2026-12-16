#!/usr/bin/env bash
set -euo pipefail
qa=$(cd "$(dirname "$0")" && pwd)
out="${1:-standalone-srt-qa-results}"
mkdir -p "$out"
pkg=com.studiosubtitle
apk=app/build/outputs/apk/debug/app-debug.apk
adb install -r "$apk"
adb shell pm clear "$pkg"
adb shell 'mkdir -p /sdcard/Download; rm -f /sdcard/Download/studio-qa-ja.ja.srt'
for file in studio-qa-ja.srt studio-qa-bad.srt; do
    adb push "$qa/$file" "/sdcard/Download/$file"
    adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file:///sdcard/Download/$file"
done
adb shell am start -W -n "$pkg/.MainActivity"
dump() {
    adb shell rm -f /sdcard/studio-srt-qa.xml
    adb shell uiautomator dump /sdcard/studio-srt-qa.xml >/dev/null 2>&1 || return 1
    adb exec-out cat /sdcard/studio-srt-qa.xml > "$out/current.xml" || return 1
    grep -q '<hierarchy' "$out/current.xml"
}
locate() {
    python3 - "$out/current.xml" "$1" <<'PY'
from xml.etree import ElementTree as ET
import re,sys
p=re.compile(sys.argv[2],re.I|re.S)
for node in ET.parse(sys.argv[1]).iter("node"):
    candidates=[node.get(k,'') for k in ('text','content-desc','resource-id')]
    if not any(p.search(v) for v in candidates): continue
    b=[int(i) for i in re.findall(r'\d+',node.get('bounds',''))]
    if len(b)==4 and b[2]>b[0] and b[3]>b[1]:
        print((b[0]+b[2])//2,(b[1]+b[3])//2); break
else: sys.exit(1)
PY
}
wait_ui() {
    local i
    for i in {1..12}; do
        if dump && locate "$1"; then return; fi
        sleep .3
    done
    echo "Expected UI not found: $1" >&2
    return 1
}
tap_xy() { local x y; read -r x y <<< "$1"; adb shell input tap "$x" "$y"; }
tap() { local xy; xy=$(wait_ui "$1"); tap_xy "$xy"; }
save() { cp "$out/current.xml" "$out/$1.xml"; adb exec-out screencap -p > "$out/$1.png"; }
download_dir() {
    dump
    if locate '^Downloads$' >/dev/null; then return; fi
    tap 'Show roots|Open navigation drawer|Show folders'
    tap '^Downloads$'
}
pick_file() {
    local name="$1"
    tap '^Import SRT$'
    dump
    if ! locate "$name" >/dev/null; then download_dir; fi
    tap "$name"
}
wait_ui '^Import SRT$'; save home
pick_file '^studio-qa-bad\.srt$'
wait_ui 'Cue end time must be after its start time'
python3 - "$out/current.xml" <<'PY'
import sys
s=open(sys.argv[1]).read().lower()
assert any(w in s for w in ('ends before', 'end time', 'timing', 'time range', 'later than', 'after its start', 'positive duration', 'before it starts', 'invalid', 'start and end')), s
assert 'local subtitle project' not in s
PY
[[ -z $(adb exec-out "run-as $pkg sh -c 'find files/studio/projects -name \"*.json\" 2>/dev/null'") ]]
save invalid
pick_file '^studio-qa-ja\.srt$'
wait_ui 'LOCAL SUBTITLE PROJECT'
wait_ui '2 cues.*No media needed'
wait_ui '00:00:01\.250.*00:00:03\.500'
wait_ui '00:00:08\.030.*00:00:11\.060'
wait_ui 'おはようございます。.*今日もいい天気ですね。|今日もいい天気ですね。'
wait_ui '^Translate to English$'
if locate '^(Transcribe|Run transcription|Choose an audio track|Save audio)$'; then echo 'Media action on text-only project'; exit 1; fi
save imported
# Read project files through run-as to verify explicitly no attached media/ASR result.
adb exec-out "run-as $pkg sh -c 'cat files/studio/projects/*.json'" > "$out/project.json"
python3 - "$out/project.json" <<'PY'
import json,sys
p=json.load(open(sys.argv[1])); assert p["mode"]=="SUBTITLE_ONLY" and p["uri"]=="" and p["track"]==-1
PY
[[ -z $(adb exec-out "run-as $pkg sh -c 'find files/studio/audio -type f 2>/dev/null; find files/studio/projects -name \"*.raw-ja.srt\" 2>/dev/null'") ]]
tap '00:00:01\.250.*00:00:03\.500'
wait_ui '^Edit cue 1$'
tap 'おはようございます。'
adb shell input keyevent KEYCODE_MOVE_END
adb shell input text QAEDIT
adb shell input keyevent KEYCODE_BACK
tap '^Save cue$'
wait_ui 'QAEDIT'
save edited
# Saving is asynchronous; a Compose edit alone does not certify disk persistence.
id=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["id"])' "$out/project.json")
for i in {1..40}; do
    adb exec-out run-as "$pkg" cat "files/studio/projects/$id.cues" > "$out/cues-before-stop.json"
    if grep -q QAEDIT "$out/cues-before-stop.json"; then break; fi
    sleep 0.2
done
grep -q QAEDIT "$out/cues-before-stop.json"
echo "Edited cue confirmed on disk before stopping"
adb shell am force-stop "$pkg"
adb shell am start -W -n "$pkg/.MainActivity"
wait_ui '^Import SRT
adb exec-out run-as "$pkg" cat "files/studio/projects/$id.cues" > "$out/cues-after-restart.json"
cmp "$out/cues-before-stop.json" "$out/cues-after-restart.json"
if ! wait_ui 'QAEDIT'; then
    adb exec-out screencap -p > "$out/reopened-missing-edit.png"
    exit 1
fi
save reopened
tap '^Save Japanese SRT$'
download_dir
tap '^Save$'
wait_ui 'SRT exported|LOCAL SUBTITLE PROJECT'
adb pull /sdcard/Download/studio-qa-ja.ja.srt "$out/exported-ja.srt"
adb pull /sdcard/Download/studio-qa-ja.srt "$out/original-after.srt"
cmp "$qa/studio-qa-ja.srt" "$out/original-after.srt"
python3 - "$qa/studio-qa-ja.srt" "$out/exported-ja.srt" <<'PY'
import re,sys
def parse(file):
    cues=[]
    for block in open(file,encoding='utf-8-sig').read().strip().split('\n\n'):
        no,timing,*text=block.splitlines()
        assert re.fullmatch(r'\d+',no) and '-->' in timing
        cues.append((no,timing,'\n'.join(text)))
    return cues
before,after=map(parse,sys.argv[1:])
assert len(after)==2 and [x[:2] for x in after]==[x[:2] for x in before]
assert after[0][2].replace('QAEDIT','')==before[0][2] and after[0][2].count('QAEDIT')==1
assert after[1]==before[1]
print('PASS: real SAF import, local edit persisted after restart, export exact cue times, input unchanged, malformed does not create project.')
PY

tap '^Open latest project
adb exec-out run-as "$pkg" cat "files/studio/projects/$id.cues" > "$out/cues-after-restart.json"
cmp "$out/cues-before-stop.json" "$out/cues-after-restart.json"
if ! wait_ui 'QAEDIT'; then
    adb exec-out screencap -p > "$out/reopened-missing-edit.png"
    exit 1
fi
save reopened
tap '^Save Japanese SRT$'
download_dir
tap '^Save$'
wait_ui 'SRT exported|LOCAL SUBTITLE PROJECT'
adb pull /sdcard/Download/studio-qa-ja.ja.srt "$out/exported-ja.srt"
adb pull /sdcard/Download/studio-qa-ja.srt "$out/original-after.srt"
cmp "$qa/studio-qa-ja.srt" "$out/original-after.srt"
python3 - "$qa/studio-qa-ja.srt" "$out/exported-ja.srt" <<'PY'
import re,sys
def parse(file):
    cues=[]
    for block in open(file,encoding='utf-8-sig').read().strip().split('\n\n'):
        no,timing,*text=block.splitlines()
        assert re.fullmatch(r'\d+',no) and '-->' in timing
        cues.append((no,timing,'\n'.join(text)))
    return cues
before,after=map(parse,sys.argv[1:])
assert len(after)==2 and [x[:2] for x in after]==[x[:2] for x in before]
assert after[0][2].replace('QAEDIT','')==before[0][2] and after[0][2].count('QAEDIT')==1
assert after[1]==before[1]
print('PASS: real SAF import, local edit persisted after restart, export exact cue times, input unchanged, malformed does not create project.')
PY

wait_ui '^LOCAL SUBTITLE PROJECT
adb exec-out run-as "$pkg" cat "files/studio/projects/$id.cues" > "$out/cues-after-restart.json"
cmp "$out/cues-before-stop.json" "$out/cues-after-restart.json"
if ! wait_ui 'QAEDIT'; then
    adb exec-out screencap -p > "$out/reopened-missing-edit.png"
    exit 1
fi
save reopened
tap '^Save Japanese SRT$'
download_dir
tap '^Save$'
wait_ui 'SRT exported|LOCAL SUBTITLE PROJECT'
adb pull /sdcard/Download/studio-qa-ja.ja.srt "$out/exported-ja.srt"
adb pull /sdcard/Download/studio-qa-ja.srt "$out/original-after.srt"
cmp "$qa/studio-qa-ja.srt" "$out/original-after.srt"
python3 - "$qa/studio-qa-ja.srt" "$out/exported-ja.srt" <<'PY'
import re,sys
def parse(file):
    cues=[]
    for block in open(file,encoding='utf-8-sig').read().strip().split('\n\n'):
        no,timing,*text=block.splitlines()
        assert re.fullmatch(r'\d+',no) and '-->' in timing
        cues.append((no,timing,'\n'.join(text)))
    return cues
before,after=map(parse,sys.argv[1:])
assert len(after)==2 and [x[:2] for x in after]==[x[:2] for x in before]
assert after[0][2].replace('QAEDIT','')==before[0][2] and after[0][2].count('QAEDIT')==1
assert after[1]==before[1]
print('PASS: real SAF import, local edit persisted after restart, export exact cue times, input unchanged, malformed does not create project.')
PY

wait_ui '^studio-qa-ja\.srt
adb exec-out run-as "$pkg" cat "files/studio/projects/$id.cues" > "$out/cues-after-restart.json"
cmp "$out/cues-before-stop.json" "$out/cues-after-restart.json"
if ! wait_ui 'QAEDIT'; then
    adb exec-out screencap -p > "$out/reopened-missing-edit.png"
    exit 1
fi
save reopened
tap '^Save Japanese SRT$'
download_dir
tap '^Save$'
wait_ui 'SRT exported|LOCAL SUBTITLE PROJECT'
adb pull /sdcard/Download/studio-qa-ja.ja.srt "$out/exported-ja.srt"
adb pull /sdcard/Download/studio-qa-ja.srt "$out/original-after.srt"
cmp "$qa/studio-qa-ja.srt" "$out/original-after.srt"
python3 - "$qa/studio-qa-ja.srt" "$out/exported-ja.srt" <<'PY'
import re,sys
def parse(file):
    cues=[]
    for block in open(file,encoding='utf-8-sig').read().strip().split('\n\n'):
        no,timing,*text=block.splitlines()
        assert re.fullmatch(r'\d+',no) and '-->' in timing
        cues.append((no,timing,'\n'.join(text)))
    return cues
before,after=map(parse,sys.argv[1:])
assert len(after)==2 and [x[:2] for x in after]==[x[:2] for x in before]
assert after[0][2].replace('QAEDIT','')==before[0][2] and after[0][2].count('QAEDIT')==1
assert after[1]==before[1]
print('PASS: real SAF import, local edit persisted after restart, export exact cue times, input unchanged, malformed does not create project.')
PY

adb exec-out run-as "$pkg" cat "files/studio/projects/$id.cues" > "$out/cues-after-restart.json"
cmp "$out/cues-before-stop.json" "$out/cues-after-restart.json"
if ! wait_ui 'QAEDIT'; then
    adb exec-out screencap -p > "$out/reopened-missing-edit.png"
    exit 1
fi
save reopened
tap '^Save Japanese SRT$'
download_dir
tap '^Save$'
wait_ui 'SRT exported|LOCAL SUBTITLE PROJECT'
adb pull /sdcard/Download/studio-qa-ja.ja.srt "$out/exported-ja.srt"
adb pull /sdcard/Download/studio-qa-ja.srt "$out/original-after.srt"
cmp "$qa/studio-qa-ja.srt" "$out/original-after.srt"
python3 - "$qa/studio-qa-ja.srt" "$out/exported-ja.srt" <<'PY'
import re,sys
def parse(file):
    cues=[]
    for block in open(file,encoding='utf-8-sig').read().strip().split('\n\n'):
        no,timing,*text=block.splitlines()
        assert re.fullmatch(r'\d+',no) and '-->' in timing
        cues.append((no,timing,'\n'.join(text)))
    return cues
before,after=map(parse,sys.argv[1:])
assert len(after)==2 and [x[:2] for x in after]==[x[:2] for x in before]
assert after[0][2].replace('QAEDIT','')==before[0][2] and after[0][2].count('QAEDIT')==1
assert after[1]==before[1]
print('PASS: real SAF import, local edit persisted after restart, export exact cue times, input unchanged, malformed does not create project.')
PY
