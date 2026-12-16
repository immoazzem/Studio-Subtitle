#!/usr/bin/env bash
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
stage="$(realpath "${1:?built stage directory}")"
payload="$(realpath "${2:?verified pretrained Tiny and licensed neutral PCM}")"
serial="${ANDROID_SERIAL:?explicit isolated QA device serial}"
adb="${ANDROID_HOME:?}/platform-tools/adb"
abi="$(cat "$stage/abi")"
[[ "$abi" = arm64-v8a || "$abi" = x86_64 ]]
[[ "$(timeout 10 "$adb" -s "$serial" shell getprop ro.product.cpu.abi | tr -d '\r')" = "$abi" ]]
(cd "$payload"; sha256sum -c --strict "$here/payload.sha256")
target="/data/local/tmp/studio-tiny-qa-$$"
trap 'timeout 12 "$adb" -s "$serial" shell rm -rf "$target" >/dev/null 2>&1 || true' EXIT
timeout 15 "$adb" -s "$serial" shell mkdir "$target"
timeout 90 "$adb" -s "$serial" push "$stage/studio_tiny_cpu_probe" "$stage/libc++_shared.so" "$payload/model" "$payload/neutral-ja.f32" "$target/" >/dev/null
timeout 15 "$adb" -s "$serial" shell chmod 700 "$target/studio_tiny_cpu_probe"
while read -r expected path; do
    got="$(timeout 50 "$adb" -s "$serial" shell sha256sum "$target/$path" | awk '{print $1}')"
    [[ "$got" = "$expected" ]]
done < "$here/payload.sha256"
for seconds in 31 93; do
    for mode in 0 1; do
        data="$(timeout 240 "$adb" -s "$serial" shell -T "LD_LIBRARY_PATH=$target $target/studio_tiny_cpu_probe $target/model $target/neutral-ja.f32 $mode $seconds")"
        windows=$(((seconds+29)/30))
        [[ $(grep -Ec "^QA_RESULT $mode $seconds $windows [1-9][0-9]* 1$" <<< "$data") = 1 ]]
        [[ -z $(grep -Ev '^(QA_STATS [0-9]+ [0-9]+ -?[0-9]+|QA_RESULT [0-9]+ [0-9]+ [0-9]+ [0-9]+ 1)$' <<< "$data") ]]
        printf '%s\n' "$data"
    done
done
echo STUDIO_TINY_NATIVE_PRECISION_QA_PASS
