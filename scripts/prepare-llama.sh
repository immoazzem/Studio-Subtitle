#!/usr/bin/env bash
set -euo pipefail
repo="$(cd "$(dirname "$0")/.." && pwd)"
source_dir="${1:-$repo/third_party/llama.cpp}"
pin=08c00f2becc85024ef5cb4d705e402bf9a65b0a0
if [[ ! -e "$source_dir/.git" ]]; then
    mkdir -p "$source_dir"
    git -C "$source_dir" init -q
    git -C "$source_dir" remote add origin https://github.com/ggml-org/llama.cpp.git
fi
if [[ "$(git -C "$source_dir" rev-parse HEAD 2>/dev/null || true)" != "$pin" ]]; then
    git -C "$source_dir" fetch -q --depth 1 origin "$pin"
    git -C "$source_dir" checkout -q --detach FETCH_HEAD
fi
test "$(git -C "$source_dir" rev-parse HEAD)" = "$pin"
test -z "$(git -C "$source_dir" status --porcelain --untracked-files=no)"
