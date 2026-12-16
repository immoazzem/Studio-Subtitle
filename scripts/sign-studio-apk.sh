#!/usr/bin/env bash
# Gradle builds unsigned; this step alone receives owner signing inputs.
set -euo pipefail
umask 077
input="$1"
output="$2"
tools="$3"
: "${STUDIO_RELEASE_KEYSTORE_B64:?Configure the stable signing keystore secret}"
: "${STUDIO_RELEASE_STORE_PASSWORD:?Configure the stable signing store password secret}"
: "${STUDIO_RELEASE_KEY_ALIAS:?Configure the stable signing key alias secret}"
: "${STUDIO_RELEASE_KEY_PASSWORD:?Configure the stable signing key password secret}"
test -f "$input"
temp="$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/studio-signing.XXXXXXXX")"
trap 'rm -rf -- "$temp"' EXIT
key="$temp/owner.p12"
printf '%s' "$STUDIO_RELEASE_KEYSTORE_B64" | base64 --decode > "$key"
unset STUDIO_RELEASE_KEYSTORE_B64
test -s "$key"
"$tools/zipalign" -c -P 16 4 "$input"
mkdir -p "$(dirname "$output")"
"$tools/apksigner" sign --ks "$key" --ks-type PKCS12 --ks-key-alias "$STUDIO_RELEASE_KEY_ALIAS" \
  --ks-pass env:STUDIO_RELEASE_STORE_PASSWORD --key-pass env:STUDIO_RELEASE_KEY_PASSWORD \
  --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
  --v4-signing-enabled false --out "$output" "$input"
