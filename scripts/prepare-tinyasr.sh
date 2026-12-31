#!/usr/bin/env bash
# Fetch only the pinned Rust source/header/license archive. Never copy model weights.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
pin=c2e03f26442ab2e4b9e14c3919a85eede2f86d84
archive_sha=c40ca232488a3f063734c837c55fb50e23e940532eec0c312bc6680f0ccb7009
destination="$root/third_party/tinyasr-source.tar"
verify_archive() { printf '%s  %s\n' "$archive_sha" "$1" | sha256sum --check --status; }
if [[ -e "$destination" ]]; then
    verify_archive "$destination" || { echo 'Unverified TinyASR source archive.' >&2; exit 1; }
    exit 0
fi
mkdir -p "$root/third_party"
tmp="$(mktemp -d "$root/third_party/.tinyasr-source.XXXXXXXX")"
trap 'rm -rf -- "$tmp"' EXIT
if [[ -n "${STUDIO_TINYASR_SOURCE_CHECKOUT:-}" ]]; then
    # Developer-local optional source; the exact pinned archive SHA is still
    # independently checked. Archive tracked files, not mutable working files.
    checkout="$STUDIO_TINYASR_SOURCE_CHECKOUT"
else
    checkout="$tmp/git"
    git init -q "$checkout"
    git -C "$checkout" remote add origin https://github.com/dkaraush/tinyasr.git
    git -C "$checkout" config remote.origin.promisor true
    git -C "$checkout" config remote.origin.partialclonefilter blob:none
    git -C "$checkout" fetch -q --no-tags --depth=1 --filter=blob:none origin "$pin"
    git -C "$checkout" sparse-checkout set --no-cone /Cargo.toml /LICENSE /README.md /src/ /include/
    git -C "$checkout" checkout -q --detach "$pin"
fi
test "$(git -C "$checkout" rev-parse "$pin^{commit}")" = "$pin"
git -C "$checkout" -c tar.umask=0002 archive --format=tar "$pin" Cargo.toml LICENSE README.md src include > "$tmp/pinned.tar"
verify_archive "$tmp/pinned.tar" || { echo 'Pinned TinyASR source archive SHA mismatch.' >&2; exit 1; }
mv -T "$tmp/pinned.tar" "$destination"
