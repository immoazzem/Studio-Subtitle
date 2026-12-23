# Isolated Balanced large-v2 Android smoke (QA only)

This branch adds a standalone, opt-in ARM64 smoke program. It does **not**
enable Balanced in the app, change packaged JNI exports or create an APK.
The 2026-12-23 host FP32/INT8 evidence is separate.

## Local verification

`g++ -std=c++17 -Wall -Wextra -Werror test_android_smoke_contract.cpp -o /tmp/contract-test && /tmp/contract-test`
validates fixed-size/finite features, ordered bounded timestamps, alignment
bounds/order and finite token probabilities (11 guard cases).
`g++ -std=c++17 -fsyntax-only -I <pinned-ct2>/include android_smoke.cpp`
was checked successfully against actual CTranslate2 headers at
8d91aa08225004755360daa43deb62b35b1ed65d. The Python generator passed
`python -m py_compile generate_android_features.py`. No Android NDK link,
ARM inference, feature generation on device, app integration or signing
is claimed from these checks.

## Next verification on a permitted ARM64 test device

1. Verify and generate exact host features with
   `python generate_android_features.py MODEL_DIR UPSTREAM_DIR neutral-ja.f32 neutral-ja.mel.f32`.
   Use the same pinned files/fixture/upstream as README.md. The generator
   verifies the full model, exact fixture, tokenizer/default suppression,
   and padded mel bytes, and prints the feature SHA-256.
2. Prepare the pinned, Android-patched CT2 tree via
   `scripts/prepare-classic-ct2.sh` from the repository root. Use the
   NDK 27.2.12479018 and CMake 3.22.1 toolchain and the precise flags in
   `scripts/build-android-classic-ct2.sh`. Configure a separate QA build
   with those flags plus `-DSTUDIO_CLASSIC_LARGE_V2_QA=ON`, then build
   target `studio_classic_large_v2_qa`. Verify the output is AArch64 ELF.
   The target is excluded by default; no APK packaging.
3. For authorized test hardware only, stage the executable, NDK
   libc++_shared.so, four model files and the neutral generated feature file
   in a disposable private directory. Independently compare SHA-256 and
   lengths of all files with the pinned manifest and generated feature hash
   before running; do not upload any private files to device labs without
   authorization. Execute with LD_LIBRARY_PATH pointing to that directory
   and capture exit status plus the BALANCED_LARGE_V2_QA_PASS metrics.
   The executable accepts verified paths, checks input shape/finiteness, refuses
   precision fallback and validates the real CT2 generation/alignment output.
   Do not treat text/timestamp counts as proof of transcript equality.
4. Compare observed RSS, elapsed time, bounded timestamps and alignment.
   An Android QA executable smoke is not an app end-to-end test; separately
   verify native mel extraction, independent time anchors, long scenes/seeking,
   word grouping and SRT output, and owner-signer update compatibility.
