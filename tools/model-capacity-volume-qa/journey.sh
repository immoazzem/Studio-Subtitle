#!/bin/sh
# Only entered in a private capped tmpfs, with the synthetic inputs in this namespace.
set -eu
HERE=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd -P)
VOL=$(pwd -P)
"$HERE/probe" inspect
phase() {
  if test -f "$HERE/android-art"; then
    CLASSPATH="$HERE/fixture.jar" /system/bin/app_process /system/bin com.studiosubtitle.CapacityJourney "$1" "$VOL" "$HERE/probe"
  else
    java -cp "$HERE/classes" com.studiosubtitle.CapacityJourney "$1" "$VOL" "$HERE/probe"
  fi
}
snap() {
  for file in "$@"; do
    test -f "$file"
    stat -c '%d:%i:%s:%b:%h:%a' "$file"
    sha256sum "$file"
  done
}
phase seed
mkdir rejected-subdir
if rejection=$(cd rejected-subdir && "$HERE/probe" inspect 2>&1); then echo 'subdirectory incorrectly accepted'; exit 1; fi
printf '%s\n' "$rejection" | grep -F 'not a dedicated tmpfs device'
g=$(cat owner.id); other=$(cat other.id)
d="admission/studio-model-job-$g"
o="admission/studio-model-job-$other"
fixed() {
  snap source.bin owner.id other.id installed-internal.sentinel installed-path.sentinel \
       admission/studio-model-owner-v1 "$d/writer.lock" "$d/receipt" "$d/prefix.part" "$d/prefix.part.anchor" \
       "$o/writer.lock" "$o/unrelated.sentinel"
}
old=$(fixed)
phase pressure
test "$(fixed)" = "$old"
partial=$(snap "$d/candidate.bin" "$d/candidate.bin.anchor")
test "$(sha256sum "$d/candidate.bin" | cut -c 1-64)" = 89fc6903dd7242020e3e4f99ae3bf6ade1919e3c27d5cbb21d90cda265e6e8a5
stamp=$(snap identities)
phase observe-full
phase observe-full
phase reject-recovery-full
test "$(fixed)" = "$old"
test "$(snap "$d/candidate.bin" "$d/candidate.bin.anchor")" = "$partial"
phase release-fixture-pressure
"$HERE/probe" inspect
phase observe-space
phase wrong-owner-space
if red=$(phase baseline-no-recovery 2>&1); then echo "unexpected baseline pass"; exit 1; fi
printf '%s\n' "$red" | grep -F 'BASELINE: ordinary release did not recover the bytes'
test ! -e "$d/qa-explicit-retry.bin"
test "$(fixed)" = "$old"
test "$(snap "$d/candidate.bin" "$d/candidate.bin.anchor")" = "$partial"
phase explicit-recover
phase inspect-complete
test "$(fixed)" = "$old"
test "$(snap "$d/candidate.bin" "$d/candidate.bin.anchor")" = "$partial"
test "$(sha256sum "$d/qa-explicit-retry.bin" | cut -c 1-64)" = 693adf6af19630b43687b7742cfe83dc8f57ac04612145ea7a3d4d3c770c4ddd
test "$(stat -c %s "$d/qa-explicit-retry.bin")" = 2097189
printf '%s\n' "MATCHING OWNER, SOURCE, RECEIPT, PREFIX AND SENTINELS:" "$old" "RETAINED PARTIAL:" "$partial"
test "$(snap identities)" = "$stamp"
snap "$d/qa-explicit-retry.bin"
printf '%s\n' 'CAPACITY_JOURNEY_COMPLETE phases=10; retained owner; no installation or release'
