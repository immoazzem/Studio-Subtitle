# Balanced native decode profile — isolated host QA, 2026-12-23

This is a native C++ integration stage on the private Balanced bundle/cache QA branch. It does not change the JNI dispatch, UI or existing Tiny routes. A future caller must verify the pinned large-v2 manifest before constructing the Balanced session. No model is silently substituted. The original Tiny constructor, arbitrary caller options, cancellation checkpoints and single-session gate remain. The Balanced wrapper uses CPU INT8_FLOAT32 with four threads, verifies the effective precision from the actual CT2 replica, and exposes only the pinned Japanese timestamp prompt and desktop Balanced first-pass settings (beam 2, patience 1.2, repetition 1.5, no-repeat 3, max 448, scores/no-speech, blank, first timestamp 50). The pinned config's default suppression set matches the 88 desktop IDs; previous tokenizer test reported matching sets.

## Evidence
- Red: a temporary Balanced wrapper forwarding through unchanged Tiny (FP32, one thread, greedy 224) failed four of 11 checks: precision/threads, options, scores and suppression, effective FP32 fallback.
- Green: 11/11 host control checks passed using the test-only CT2 capture stub, including Tiny compatibility, cancellation, malformed features, close and no precision fallback. This is logic verification, not inference.
- Compiled the actual updated header and both unchanged JNI C++ translation units using the real pinned CT2 headers at 8d91aa08225004755360daa43deb62b35b1ed65d and OpenJDK 21+35 JNI headers, host GCC syntax only.
- Linked the actual native wrappers against the installed x86-64 CTranslate2 4.8.3 wheel library (SHA-256 9a28d257e726d2a3db337fa5e10f31cd190975955f6b3a9bb01801eb2f1e6975). Both constructors rejected an absent model path with actual CT2's missing model.bin exception; exit 0. Initial runtime dependency lookup needed the wheel's lib directory; after setting LD_LIBRARY_PATH the test passed (sandbox emitted nonfatal UCX VFS warning). The JRE lacked JNI headers; the successful syntax check used the pinned OpenJDK source headers.

## Reproduce from repository root
```sh
QA=tools/classic-balanced-large-v2-qa
SRC=app/src/main/cpp/classic_ct2
g++ -std=c++17 -Wall -Wextra -Werror -I "$QA/native-profile-stub" -I "$SRC" "$QA/test_native_profile.cpp" -o /tmp/studio-profile-test
/tmp/studio-profile-test
# With the pinned CT2 source headers and a compatible JNI header directory:
g++ -std=c++17 -fsyntax-only -I "$CT2_INCLUDE" -I "$JNI_INCLUDE" "$SRC/classic_jni.cpp" "$SRC/classic_long_jni.cpp"
# With an actual matching host library, use the missing-model smoke:
g++ -std=c++17 -I "$CT2_INCLUDE" -I "$SRC" "$QA/real_native_profile_smoke.cpp" "$CT2_LIBRARY" -o /tmp/studio-profile-api
LD_LIBRARY_PATH="$(dirname "$CT2_LIBRARY")" /tmp/studio-profile-api
```

Actual Android compile/link and device inference with full weight, dynamic seek/temperature fallback, DTW alignment/cue export and signing remain outstanding. Neither the profile nor cache is enabled in the app. No release or main change.

Stored source/test commit `1dd7f4eb15b351aea6bfdc618087e93395c62e91`; all four committed files verified byte-identical to tested host files.
