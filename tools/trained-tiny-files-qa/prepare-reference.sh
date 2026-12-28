#!/usr/bin/env bash
set -euo pipefail
repo=$PWD; dep=$repo/third_party/crispasr; upstream=$RUNNER_TEMP/tiny-upstream
pin=ce620b0cf3686d3a1a98ad1777ab85005aba5d7f
test "$(git -C "$dep" rev-parse HEAD)" = "$pin"
# Detached, unmodified runtime and ggml; reuse already-fetched source objects, not the Android patches.
git -C "$dep" worktree add --quiet --detach "$upstream" "$pin"
git -C "$upstream" diff --exit-code HEAD --ignore-submodules=all
for sub in ggml third_party/c2pa-audio; do
  revision="$(git -C "$dep" rev-parse "HEAD:$sub")"
  test -d "$upstream/$sub"; test -z "$(ls -A "$upstream/$sub")"
  git -C "$dep/$sub" archive --format=tar "$revision" | tar -xf - -C "$upstream/$sub"
  echo "Pristine $sub from $revision"
done
cp tools/trained-tiny-files-qa/reference.cpp "$upstream/tiny-files-oracle.cpp"
cat >> "$upstream/CMakeLists.txt" <<'EOF'
add_executable(tiny_files_reference tiny-files-oracle.cpp)
target_compile_features(tiny_files_reference PRIVATE cxx_std_17)
target_include_directories(tiny_files_reference PRIVATE include src)
target_link_libraries(tiny_files_reference PRIVATE crispasr-lib firered-vad)
EOF
cmake -G Ninja -S "$upstream" -B "$RUNNER_TEMP/tiny-host" -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_C_COMPILER=clang -DCMAKE_CXX_COMPILER=clang++ -DBUILD_SHARED_LIBS=OFF \
  -DCRISPASR_BUILD_TESTS=OFF -DCRISPASR_BUILD_EXAMPLES=OFF -DCRISPASR_BUILD_SERVER=OFF \
  -DCRISPASR_NO_C2PA_NATIVE=ON -DCRISPASR_OPUS=OFF -DCRISPASR_AMR=OFF -DCRISPASR_CURL=OFF \
  -DGGML_NATIVE=OFF -DGGML_AVX=OFF -DGGML_AVX2=OFF -DGGML_FMA=OFF -DGGML_F16C=OFF -DGGML_BMI2=OFF \
  -DGGML_OPENMP=OFF -DGGML_BACKEND_DL=OFF -DGGML_VULKAN=OFF -DGGML_CUDA=OFF -DCMAKE_DISABLE_FIND_PACKAGE_OpenMP=ON
cmake --build "$RUNNER_TEMP/tiny-host" --target tiny_files_reference --parallel 3
oracle=$(find "$RUNNER_TEMP/tiny-host" -name tiny_files_reference -type f -executable)
test -n "$oracle"; printf '%s\n' "$oracle" > "$RUNNER_TEMP/tiny-oracle-path"
