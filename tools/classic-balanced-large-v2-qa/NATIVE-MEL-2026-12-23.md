# Native Mel compatibility QA — 2026-12-23

Actual x86_64 host C++ check against the prior neutral Japanese fixture.
No model required, no Android device run, no production app change.

Source from main 7c952f1f248e56ab6bff3c22918185b3ca5f7213:
`classic_mel.cpp` Git blob 3e4668caea368a9fb03babda1e8a858dd90b5814;
`classic_mel.h` c0e925f92a7f9c5e862ef38b974e92a6a422e9bd.
Exact input hashes:
- 144000 float32 samples (9 seconds) neutral-ja.f32:
  826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd
- 960000 bytes reference neutral-ja.mel.f32, prior pinned Faster-Whisper:
  d8e45c7203a3c994aa83d63f823a852f816deafedb6bdfacfd39b2b88c2a6d03

Build using actual source, not a mock:
```sh
g++ -std=c++17 -O2 -ffp-contract=off \
  app/src/main/cpp/classic_ct2/classic_mel.cpp \
  tools/classic-balanced-large-v2-qa/mel_compare.cpp \
  -I app/src/main/cpp/classic_ct2 -o mel-compare
./mel-compare neutral-ja.f32 neutral-ja.mel.f32
```

240000 finite elements per tensor (80x3000). Both native paths receive
the same 480000-sample zero-padded PCM that generated the historical
host reference for the large-v2 smoke.

| Path | Max absolute error | Mean absolute error | RMS error | Values > 1e-4 |
|---|---:|---:|---:|---:|
| Native padded tiny_log_mel vs reference | 1.192092896e-7 | 1.902133226e-9 | 1.245948574e-8 | 0 |
| Native padded TinyLogicalMel vs reference | 1.192092896e-7 | 1.902133226e-9 | 1.245948574e-8 | 0 |
| Padded native vs padded logical | 0 | 0 | 0 | 0 |
| Existing short-clip native vs padded host (NOT equivalent) | 0.7161767483 | 0.5010279377 | 0.5990014128 | 167920 |

Active-frame maximum error for short clip was 1.192092896e-7; tail
difference is due to short-path zero feature padding instead of padding
PCM to 30 seconds. This does not demonstrate a Tiny defect: existing
short path implements a different explicit contract. Any Balanced
integration must preserve the verified padded PCM semantics for this
reference, not silently substitute unpadded Tiny features.

The gate enforces padded native/logical error <=1e-5 vs reference and
native/logical mutual error <=1e-6. It exited 0 on genuine reference.
Negative control: mutate a single reference float by +0.01; gate prints
PADDED_NATIVE_MEL_QA_FAIL and exits 1, both padded comparisons max error
0.009999990463. Original reference unmodified.

Host numerical evidence only. Not an Android runtime test, not
WhisperJAV end-to-end or full long-form feature equivalence, not an APK.
Further work: authorized Android device run of isolated large-v2 test;
then actual native mel/audio pipeline hookup, long-scene timing and
export verification. Existing signing and release constraints unchanged.
