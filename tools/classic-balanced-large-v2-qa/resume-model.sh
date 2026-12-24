#!/usr/bin/env bash
# Public pinned weights; resume only, never silently discard verified/partial bytes.
set -euo pipefail
root="$(cd "$(dirname "$0")" && pwd)"
cache="$root/large-v2-f0fe81560cb8b68660e564f55dd99207059c092e"
base='https://huggingface.co/Systran/faster-whisper-large-v2/resolve/f0fe81560cb8b68660e564f55dd99207059c092e'
length=3086912962
sha=bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a
mkdir -p "$cache"
# Lock outside model directory; verifier requires exactly four asset names inside.
exec 9>"$root/model-download.lock"
flock -n 9 || { echo "Another cache transfer is active"; exit 3; }
for name in config.json tokenizer.json vocabulary.txt; do
 if [ ! -f "$cache/$name" ]; then curl -fsSL --max-time 45 "$base/$name" -o "$cache/$name"; fi
done
(cd "$cache"; printf '%s\n' 'd86b7a7664a12559d644aa210a32ce9a7e03913e794b7ea4fb7182de69e273a7  config.json' 'fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab  tokenizer.json' '34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913  vocabulary.txt' | sha256sum -c -)
if [ -f "$cache/model.bin" ]; then
 test "$(stat -c %s "$cache/model.bin")" = "$length"
 echo "$sha  $cache/model.bin" | sha256sum -c -
 exit 0
fi
part="$cache/model.bin.part"
start=0
if [ -f "$part" ]; then start=$(stat -c %s "$part"); fi
test "$start" -le "$length"
if [ "$start" -lt "$length" ]; then
 set +e
 curl -fL --silent --show-error -C - --connect-timeout 15 --max-time "${1:-240}" --max-filesize "$length" --output "$part" "$base/model.bin"
 status=$?
 set -e
 end=$(stat -c %s "$part" 2>/dev/null || echo 0)
 printf 'CACHE_PROGRESS before=%s after=%s total=%s curl_exit=%s\n' "$start" "$end" "$length" "$status"
 test "$end" -le "$length"
 # Timeout/other transfer failure keeps available bytes, without creating valid model.bin.
 if [ "$status" -ne 0 ] || [ "$end" -ne "$length" ]; then exit 4; fi
fi
test "$(stat -c %s "$part")" = "$length"
echo "$sha  $part" | sha256sum -c -
mv "$part" "$cache/model.bin"
echo "VERIFIED_MODEL_CACHE_COMPLETE"
