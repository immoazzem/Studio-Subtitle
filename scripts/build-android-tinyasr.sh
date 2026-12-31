#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
sdk="${1:?SDK directory}"; ndk_version="${2:?NDK version}"; build="${3:?build directory}"; generated="${4:?JNI directory}"
abi="${5:-arm64-v8a}"
case "$abi" in
  arm64-v8a) target=aarch64-linux-android; linker=aarch64-linux-android28-clang++; rust_linker=CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER ;;
  x86_64) target=x86_64-linux-android; linker=x86_64-linux-android28-clang++; rust_linker=CARGO_TARGET_X86_64_LINUX_ANDROID_LINKER ;;
  *) echo "Unsupported TinyASR ABI: $abi" >&2; exit 2 ;;
esac
rust=1.91.1
ndk="$sdk/ndk/$ndk_version"
tools="$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin"
compiler="$tools/$linker"
test -x "$compiler" && test -x "$tools/llvm-strip" && test -x "$tools/llvm-readelf"
rustup run "$rust" rustc --version
rustup target list --toolchain "$rust" --installed | grep -Fxq "$target" || {
    echo "Install with: rustup target add --toolchain $rust $target" >&2; exit 1;
}
bash "$root/scripts/prepare-tinyasr.sh"
mkdir -p "$build" "$generated/$abi"
build="$(cd "$build" && pwd)"
generated="$(cd "$generated" && pwd)"
source_dir="$(mktemp -d "$build/source.XXXXXXXX")"
trap 'rm -rf -- "$source_dir"' EXIT
tar -xf "$root/third_party/tinyasr-source.tar" -C "$source_dir"
# Upstream pinned crate has no external Cargo dependencies. Build only the std
# C API and PIC static library; the NDK linker produces the actual Android ELF.
env "$rust_linker=$compiler" CARGO_TARGET_DIR="$build/target" CC="$tools/${linker%++}"     RUSTFLAGS="-C relocation-model=pic" \
    rustup run "$rust" cargo build --offline --manifest-path "$source_dir/Cargo.toml" \
    --release --features c-api --target "$target"
archive="$build/target/$target/release/libtinyasr.a"
test -s "$archive"
native="$root/app/src/main/cpp/tinyasr"
"$compiler" -std=c++17 -O3 -fPIC -fvisibility=hidden -static-libstdc++ -shared -pthread \
    -I"$source_dir/include" "$native/tinyasr_bridge.cpp" "$native/tinyasr_jni.cpp" "$archive" \
    -Wl,--exclude-libs,ALL "-Wl,--version-script=$native/exports.map" -Wl,-z,max-page-size=16384 \
    -Wl,--no-undefined -Wl,-soname,libstudiosubtitle_tinyasr.so -ldl -llog -lm \
    -o "$build/libstudiosubtitle_tinyasr-$abi.so"
out="$generated/$abi/libstudiosubtitle_tinyasr.so"
"$tools/llvm-strip" --strip-unneeded -o "$out" "$build/libstudiosubtitle_tinyasr-$abi.so"
"$tools/llvm-readelf" -lW "$out" | awk '/^[[:space:]]*LOAD / { n++; if ($NF != "0x4000") bad=1 } END { exit !(n && !bad) }'
actual="$("$tools/llvm-readelf" --dyn-syms -W "$out" | awk '$5 == "GLOBAL" && $7 != "UND" && $7 != "ABS" { print $8 }' | LC_ALL=C sort)"
expected="$(sed -nE 's/^    (Java_[A-Za-z0-9_]+);$/\1/p' "$native/exports.map" | LC_ALL=C sort)"
test "$(printf '%s\n' "$expected" | wc -l)" -eq 7 && test "$actual" = "$expected"
echo "Verified TinyASR Android $abi: JNI exports and 16 KiB ELF LOAD alignment: $out"
