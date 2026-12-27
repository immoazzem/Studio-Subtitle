#!/usr/bin/env bash
set -euo pipefail
repo_root="$(cd "$(dirname "$0")/.." && pwd)"
checkout="${1:-$repo_root/third_party/crispasr}"
pin=ce620b0cf3686d3a1a98ad1777ab85005aba5d7f
if [[ ! -e "$checkout/.git" ]]; then
    mkdir -p "$checkout"
    git -C "$checkout" init -q
    git -C "$checkout" remote add origin https://github.com/CrispStrobe/CrispASR.git
    git -C "$checkout" fetch -q --depth 1 origin "$pin"
    git -C "$checkout" checkout -q --detach FETCH_HEAD
fi
if [[ "$(git -C "$checkout" rev-parse HEAD)" != "$pin" ]]; then
    printf '%s\n' "Expected pinned CrispASR checkout at $pin: $checkout" >&2
    exit 1
fi
git -C "$checkout" submodule update --init --depth 1 ggml third_party/c2pa-audio
fire_job_patch="$repo_root/scripts/patches/crispasr-firered-job-control.patch"
# This patch extends the earlier frame-probability implementation (overlapping hunks).
# Accept an already-patched tree, a clean pin, or an existing probabilities-only checkout.
if ! git -C "$checkout" apply --reverse --check "$fire_job_patch" >/dev/null 2>&1; then
    fire_patch="$repo_root/scripts/patches/crispasr-firered-probabilities.patch"
    if git -C "$checkout" apply --check "$fire_patch"; then
        git -C "$checkout" apply "$fire_patch"
    elif ! git -C "$checkout" apply --reverse --check "$fire_patch"; then
        printf '%s\n' "FireRed frame probability patch is incompatible with the pinned source." >&2
        exit 1
    fi
    if ! git -C "$checkout" apply --check "$fire_job_patch"; then
        printf '%s\n' "FireRed caller-side job-control patch is incompatible with the pinned detector." >&2
        exit 1
    fi
    git -C "$checkout" apply "$fire_job_patch"
fi
control_patch="$repo_root/scripts/patches/crispasr-whisper-cpu-control.patch"
if git -C "$checkout" apply --check "$control_patch"; then
    git -C "$checkout" apply "$control_patch"
elif ! git -C "$checkout" apply --reverse --check "$control_patch"; then
    printf '%s\n' "Whisper CPU job-control patch is incompatible with the pinned source." >&2
    exit 1
fi
ggml_patch="$repo_root/scripts/patches/ggml-studio-pausable-barrier.patch"
if git -C "$checkout/ggml" apply --check "$ggml_patch"; then
    git -C "$checkout/ggml" apply "$ggml_patch"
elif ! git -C "$checkout/ggml" apply --reverse --check "$ggml_patch"; then
    printf '%s\n' "CPU pause parking patch is incompatible with the pinned ggml source." >&2
    exit 1
fi
# When embedded via add_subdirectory, CMAKE_SOURCE_DIR refers to our app.
# Scope the source references in the pinned dependency to its own project.
python3 - "$checkout/src/CMakeLists.txt" <<'PY'
import pathlib, sys
path = pathlib.Path(sys.argv[1])
source = path.read_text(encoding="utf-8")
old = "$" + "{CMAKE_SOURCE_DIR}"
new = "$" + "{PROJECT_SOURCE_DIR}"
for tail in ("/third_party/c2pa-audio", "/examples/talk-llama", "/crisp_audio/include",
             "/third_party/webrtc", "/third_party)"):
    source = source.replace(old + tail, new + tail)
path.write_text(source, encoding="utf-8")
PY
