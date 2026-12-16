#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
pin=8d91aa08225004755360daa43deb62b35b1ed65d
dir="$root/third_party/ctranslate2"
patch="$root/scripts/ct2-android-affinity.patch"
verify() {
    test "$(git -C "$1" rev-parse HEAD)" = "$pin" || return 1
    test "$(git -C "$1/third_party/ruy" rev-parse HEAD)" = 363f252289fb7a1fba1703d99196524698cb884d || return 1
    test "$(git -C "$1/third_party/ruy/third_party/cpuinfo" rev-parse HEAD)" = 082deffc80ce517f81dc2f3aebe6ba671fcd09c9 || return 1
    test "$(git -C "$1/third_party/spdlog" rev-parse HEAD)" = 76fb40d95455f249bd70824ecfcae7a8f0930fa3 || return 1
    git -C "$1" apply --reverse --check "$patch"
}
if [[ -e "$dir" ]]; then
    if verify "$dir"; then exit 0; fi
    echo "Existing Classic CT2 source is not the pinned patched checkout at $dir" >&2
    exit 1
fi
mkdir -p "$root/third_party"
tmp="$(mktemp -d "$root/third_party/.ct2-download.XXXXXXXX")"
trap 'rm -rf -- "$tmp"' EXIT
git init -q "$tmp"
git -C "$tmp" fetch -q --depth=1 https://github.com/OpenNMT/CTranslate2.git "$pin"
git -C "$tmp" checkout -q FETCH_HEAD
git -C "$tmp" submodule update --init --depth=1 -- third_party/ruy third_party/spdlog
git -C "$tmp/third_party/ruy" submodule update --init --depth=1 -- third_party/cpuinfo
git -C "$tmp" apply "$patch"
verify "$tmp"
mv -T "$tmp" "$dir"
