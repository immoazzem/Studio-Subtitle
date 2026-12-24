#!/usr/bin/env bash
# Exact official Apache-2.0 Kaldi-native-fbank and its upstream BSD-3-Clause KissFFT.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$root/third_party"
prepare(){
    local name="$1" url="$2" pin="$3"
    local dir="$root/third_party/$name"
    verify(){
        test "$(git -C "$1" rev-parse HEAD)" = "$pin" &&
        test -z "$(git -C "$1" status --porcelain --untracked-files=all)"
    }
    if [[ -e "$dir" ]]; then
        verify "$dir" || { echo "Existing $name not exact clean pinned source." >&2; exit 1; }
        return
    fi
    local tmp
    tmp="$(mktemp -d "$root/third_party/.$name.XXXXXXXX")"
    trap 'rm -rf -- "$tmp"' RETURN
    git init -q "$tmp"
    git -C "$tmp" fetch -q --depth=1 "$url" "$pin"
    git -C "$tmp" checkout -q FETCH_HEAD
    verify "$tmp"
    mv -T "$tmp" "$dir"
    trap - RETURN
}
prepare kaldi-native-fbank https://github.com/csukuangfj/kaldi-native-fbank.git b09e686fe2084732ddd30d1ef80acfc0f13eaf01
prepare firered-kissfft https://github.com/mborgerding/kissfft.git febd4caeed32e33ad8b2e0bb5ea77542c40f18ec
