#!/usr/bin/env bash
# Real external model files only, never generated/embedded APK model weights.
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
asr="${1:?decompressed Japanese .tzf path}"
vad="${2:?decompressed Silero VAD .onnx path}"
build="${3:-$root/app/build/tinyasr-host}"
test -s "$asr" && test -s "$vad"
rust=1.91.1
bash "$root/scripts/prepare-tinyasr.sh"
mkdir -p "$build"
build="$(cd "$build" && pwd)"
source_dir="$(mktemp -d "$build/source.XXXXXXXX")"
trap 'rm -rf -- "$source_dir"' EXIT
tar -xf "$root/third_party/tinyasr-source.tar" -C "$source_dir"
env CARGO_TARGET_DIR="$build/target" rustup run "$rust" cargo build --offline \
    --manifest-path "$source_dir/Cargo.toml" --release --features c-api
native="$root/app/src/main/cpp/tinyasr"
c++ -std=c++17 -O2 -Wall -Wextra -Werror -pthread -I"$source_dir/include" \
    "$native/tinyasr_bridge.cpp" "$native/host_contract.cpp" "$build/target/release/libtinyasr.a" \
    -ldl -lm -lrt -lutil -o "$build/tinyasr-host-contract"
args=("$asr" "$vad")
if [[ -n "${4:-}" ]]; then args+=("$4"); fi
"$build/tinyasr-host-contract" "${args[@]}"
