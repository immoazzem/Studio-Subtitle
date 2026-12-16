#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
base="$here/short-proof"
apk="$(realpath "${1:?retained built QA APK}")"
payload="$(realpath "${2:?verified Tiny payload root}")"
out="$(realpath -m "${3:?runner-private temporary output}")"
[[ ! -e "$out" ]]
mkdir -p "$out"
for pair in \
    '6d45743ba2afca83c857621cbc477b6bae614e14 verify-emulator.sh' \
    '4693285844d2fb37f188965a3c2760997d12a0af complete-ja.wav' \
    '65eb2bf85d66d9a5ac46c0707a5811f7ca549b47 partial-ja.wav'; do
    read -r sha name <<< "$pair"
    [[ "$(git hash-object "$base/$name")" = "$sha" ]]
done
export STUDIO_SHORT_APK="$apk" STUDIO_SHORT_MODEL_SOURCE="$payload/model"
cp "$base/"{complete-ja.wav,partial-ja.wav} "$out/"
python3 - "$base/verify-emulator.sh" "$out/verify-emulator.sh" <<'PY'
import re,sys,pathlib
src=pathlib.Path(sys.argv[1]).read_text()
def change(a,b):
    global src
    if src.count(a)!=1: raise RuntimeError("Unexpected pinned verifier source")
    src=src.replace(a,b,1)
change('apk=app/build/outputs/apk/debug/app-debug.apk','apk="$STUDIO_SHORT_APK"')
src,n=re.subn(r"(?m)^trap 'code=.*$", "trap 'exit $?' ERR", src)
assert n == 1
src,n=re.subn(r'(?m)^    curl --fail .*\\\n        "https://huggingface.co/[^\n]+$', '    cp "$STUDIO_SHORT_MODEL_SOURCE/$file" "$models/$file"', src)
assert n == 1
src,n=re.subn(r'(?m)^save\(\) \{.*\}$', 'save() { :; }', src)
assert n == 1
change('    adb logcat -d -t 600 > "$out/native-diagnostic.log"\n','')
pathlib.Path(sys.argv[2]).write_text(src)
PY
# Existing verifier still asserts exact cue content, SAF export lines and unchanged prefs.
# Capture all output privately because the verifier may print caption text.
if ! timeout 540 bash "$out/verify-emulator.sh" "$out" > "$out/raw.log" 2>&1; then
    echo 'Short Classic SAF regression failed; private raw output withheld.' >&2
    exit 1
fi
grep -q '^PASS: production CT2 tests partial without artifacts, complete cue persisted, actual SAF export exact, default engine prefs unchanged\.$' "$out/raw.log"
srt="$out/complete-ja.ja.srt"
[[ "$(wc -c < "$srt")" = 96 ]]
digest="$(sha256sum "$srt" | cut -d' ' -f1)"
[[ "$digest" =~ ^[0-9a-f]{64}$ ]]
echo "STUDIO_CLASSIC_SHORT_SAF_PASS bytes=96 sha256=$digest strict_lines=3"
