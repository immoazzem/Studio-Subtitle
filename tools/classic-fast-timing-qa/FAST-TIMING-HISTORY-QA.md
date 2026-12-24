# Classic Fast scene-local timeline and raw history QA (not a release)

This is the isolated next stage from sensitivity-dispatch checkpoint
`8c2e128cae624e7900952bba3fe4a164947160ea`. It does not enable a normal
preset, write any Japanese/English SRT, or modify the existing Balanced
job or whole-input Faster job. The previous native CT2 model/profile tests
remain the decoder evidence. This stage does not download or transfer ASR weights.

## Design and exact scopes

- `StudioClassicFastTiming.sources` binds the full raw scene sequence to the
  frozen prepared PCM, exact native sensitivity tag, locally reset decoder
  geometry and committed word IDs before any second detector can run. Empty
  scenes remain explicit. Separate Stable-ts ONNX scan restarts per nonempty,
  fully committed scene; thresholds Conservative .35 / Balanced .25 /
  Aggressive .1. Original Faster calls the same shared implementation with
  its unchanged .25 default. Deferred text never enters the second detector.
- Restore speech-time words -> original **scene** time, force order, separate
  silence mask, default regroup, Japanese dialogue prefix only when prior
  text/time checks pass. Preserve observed overhang/coverage flags; no clamp.
  The two independently demonstrated upstream Japanese merge defects still
  block both Fast and Faster final export. Failure leaves raw diagnostics.
- Historical offset **diagnostic only**: exact rounded Semantic milliseconds
  are added after scene-local raw regroup, not truncated sample/rate. Match
  actual pinned historical SRTStitcher plus srt 3.5.3 sort, +100ms repair
  observations and compose omission flags on independent synthetic input.
  The original raw rows (including repair/omission candidates) all remain;
  overlap from padded scenes is not deduplicated. This pre-dialogue view is
  not a finished scene SRT or an eligible export.
- Separate FAS1 per-project `.classic-fast-qa` history: sensitivity, scene
  index, declared rounded start/end and physical sample extent, every raw
  generated/deferred token ID and exact token bytes (including invalid UTF-8),
  committed Japanese diagnostic, each timing/regroup/prefix eligibility flag
  (null when not executed), aggregate pre-dialogue offset flag. Atomic
  raw-first fsync/checkpoint, then finish and replace only if original
  input identities still match. Missing model/timing exception/cancellation
  leaves raw checkpoint. Existing FQA1 and user cue files are untouched.
  Input adapter's already accepted fractional EOF discrepancy is preserved,
  not rejected by a narrower history rule (red-green 17-sample example).
- No normal UI/raw dispatch route is activated in this checkpoint. Before
  app debug integration, bind the current project input fingerprint, cancellation
  and explicit model checks as with the existing whole-input Faster debug job.

## Independent local and hosted verification

- 26 JVM tests passed across new routing/history/oracle tests and unchanged
  Fast plan, sensitivity dispatch, Faster native QA/history regressions.
  Missing module entry points initially failed compilation; the added
  fractional EOF history test failed independently on the real pre-fix
  validation and passed after keeping the documented adapter tolerances.
- 96 actual pinned pure stable-ts timeline reference cases (32 per threshold),
  exact masks, restoration, force-order, adjusted/omitted words and flags.
  54 eligible cases match all seven default regroup snapshots.
- 64 actual pinned WhisperJAV SRTStitcher + srt 3.5.3 fixture cases:
  exact ordered offsets, 51 upstream end repairs, 24 omissions, 129 padded
  overlap observations. Kotlin keeps all original rows and prevents export.
  Pure test fixture compressed SHA256s:
  `316a54f9823f62cd8c2d9e89acd71abc142bac78851f7338189796725c57028f`
  profile; `34062c9195ee3f262030b3e58810546f0cbb49ae662be0cc87f8e597aa745ce2`
  stitch.
- Real 66-second neutral source (CC BY 4.0 Google FLEURS Japanese,
  attributed in existing neutral fixture report at 01dd5115; original
  9s speech repeated four times around 30s silence, PCM16-quantized,
  SHA256 `a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a`).
  Actual Semantic + initial pinned Silero V6 ORT, then real native Java
  Stable-ts ONNX model with separate state each nonempty scene. Three
  sensitivities, six scenes total, one no-speech scene, five scanned.
  Independent Python ONNX + pinned stable-ts mask2timing: **5,318 probability
  rows / 55 exact intervals**. Each synthetic committed raw hypothesis
  survives raw-first history. No ASR model is invoked in this test, no
  acoustic accuracy claim or handset claim.
- Pinned WhisperJAV v1.10.4 `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`,
  Stable-ts fork `db1358dcc5f4ef7b252a64cdfa7f885e4d60d999`, Faster-Whisper
  `ed9a06cd89a93e47838f564998a6c09b655d7f43`, second separate Silero model
  `446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4` (MIT) exact 2,204,103 bytes.
  Desktop's dynamic Torch Hub reference remains a reproducibility limitation;
  prior JIT-vs-ONNX proof is limited to those observed masks, not universal.
  This pass compares independent actual ONNX runtime and pinned pure source.
- Exact tested source commit `f6c8e8aa4b03a735682f795fa2037e49a217b73b`. Hosted standard public
  [run 51629864430](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51629864430),
  **both jobs succeeded**. Independent [host job 159586256400](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51629864430/job/159586256400)
  regenerated both upstream fixtures byte-identically, 9 new tests passed,
  actual 66s source with native Java ONNX yielded the same 5,318 independent
  probability rows / 55 exact silence intervals; all history/export gates
  preserved. No new large ASR weights.
- [Android job 159586255849](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51629864430/job/159586255849):
  NDK rebuilt native `classic_faster_jni.cpp` and exact JNI export allowlist;
  `:app:testDebugUnitTest :app:lintDebug :app:assembleDebug` succeeded in 9m.
  APK verifies one ARM64 Classic CT2 bridge, 16 KiB LOAD alignment, no CT2
  or Silero weights. Native translator and WhisperSeg loader alignment/
  isolation checks passed. This is a debug package build only.
  No main merge, no release, no signing changes, no physical Galaxy S24
  Ultra inference or install-over accepted.

## Next bounded step

Integrate Fast raw debug workflow with explicit selected profile and existing
model lease, current project fingerprint and native per-scene packet; keep
stable default/export gated. Final Japanese phase defects, device and signing
must be resolved separately. No redundant large model transfer required for
timing/history tests.
