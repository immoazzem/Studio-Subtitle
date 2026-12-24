# Classic Fast bound raw project diagnostic (debug QA only)

Child of verified scene-local timing/history checkpoint
`cc8d4a2da43bf92f08dea3a7bc35fc89a7d889c0`. No normal preset, signed update,
production release or subtitle export.

## Actual app workflow

- The existing input-only Check Fast audio remains separate. On an active
  audio/video project in a debuggable build, Run raw Fast QA opens an explicit
  sensitivity confirmation (default Aggressive, exact Conservative/Balanced
  also selectable). It requires the existing shared exact large-v2 cache;
  there is no ASR model download, fallback, or changes to normal model settings.
  No permission to publish any subtitle.
- Validate the project's existing SHA-256 id from the selected provider
  fingerprint, track and media mode. Recheck the current selected project and
  provider fingerprint even when its normalized audio is already cached.
  Independently SHA-256 seal the bounded normalized audio file before planning,
  before native dispatch, and immediately before *both* atomic history commits:
  same-size/same-mtime replacement fails closed. Provider fingerprint remains
  the existing sampled metadata/head-tail fingerprint, not a full original
  source file SHA.
- Actual selected sensitivity and Semantic scene-local ASR planning drive
  the already verified native FST1 route. Each real scene dispatch is an
  independent native batch under mandatory exact bundle/cache read lease
  (no hidden Balanced substitution). Existing 2-minute / 4 GiB available RAM
  QA limits retained; only the pinned small first/second detectors may download
  with explicit confirmation. No native model load for a silent scene.
- Per-project separate FAS1 raw-first history: exact raw IDs, deferred IDs,
  token bytes and scene bounds survive; only a finished result with same
  identity and bound source can replace it. Cancellation, unavailable model,
  selection change, source change or timing failure retain prior durable raw
  diagnostic rather than publishing incomplete subtitles. Debug preview
  visibly identifies every scene, selected profile and gate; long preview
  text capped, full raw retained in history. Reopening the project reads this
  separate record. Existing Faster FQA1 and ordinary project cues unchanged.
- Actual timing path applies the previously independently verified scene-local
  Stable-ts mask/restoration, default regroup and Japanese prefix (not the
  known defective upstream phases 2.5/6), plus historical offset diagnostic.
  Flags remain explicit; incomplete/deferred or unsafe source timing blocks
  later stages. Every subtitle export flag is always false.

## Local verification

31 JVM tests passed, including five new bound-project/transaction tests. Red
compile for absent new entry point was observed. New tests cover wrong project
id/fingerprint/track/mode before planning, raw checkpoint before timing,
preservation of existing cue and Faster files, same-size/same-mtime source
replacement, selection change/cancellation after raw, plan geometry mismatch.
The host-only real native transport compiles against the same job core.

## Hosted gates (both succeeded)

Exact tested source `7ead687a8ae7fda9db2af6cde487630831b822d2`; cache driver append
`a25484fac17f50a54a8a6762ca878cfa6a8182ac` to the existing isolated cache branch,
narrow path trigger only.

1. [Android run 51636159852/job 159607256118](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51636159852/job/159607256118)
   **SUCCESS**. Full :app:testDebugUnitTest, :app:lintDebug, :app:assembleDebug
   succeeded in 11m29s. Actual NDK rebuilt `classic_faster_jni.cpp`; exact JNI
   allowlist verified. One ARM64 CT2 bridge, 16 KiB alignment, no CT2 or Silero
   weights; native translator and WhisperSeg isolation/alignment checks passed.
   Debug build only, no handset or signed install-over claim.
2. [Independent ARM64 cache-only run 51636293832/job 159607715508](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51636293832/job/159607715508)
   **SUCCESS**. Exact existing 3,086,912,962-byte model cache restored by key;
   all four model SHA-256 values checked. No new ASR model download/artifact.
   Actual cached Linux ARM64 CT2 INT8_FLOAT32/4-thread runs, composed with app
   Kotlin code, exact selected profile and real FST1 packets:
   
   | Sensitivity | Scenes | Native windows | IDs | DTW pairs | Result |
   |---|---:|---:|---:|---:|---|
   | Conservative | 1 | 2 | 63 | 1708 | original source bounds false, raw retained, no stitch rows |
   | Balanced | 2 | 2 | 96 | 1692 | exact scene timings/regroup; 2 historical offset rows; Japanese cleanup blocked |
   | Aggressive | 3 (one silent) | 2 | 96 | 1692 | exact scene timings/regroup; 2 historical offset rows; Japanese cleanup blocked |
   
   Totals: independent upstream **5 batches / 6 windows / 255 generated IDs /
   5,092 exact DTW pairs**; exact packed source and raw word timing, 5,318
   second source-detector probability rows, 55 exact silence intervals,
   217 restored/adjusted words. All 7 regroup stages compared in the four
   eligible scenes, and historical stitching matches actual upstream function.
   Actual Conservative unsafe output is explicitly retained without clamping;
   its prior flags [true,false,null,null,null,null] block regroup and export.
   Every raw-first and final FAS1 checkpoint matched its model-generated raw
   IDs/bytes; six scenes including silent middle retained. All export flags
   false. Kotlin/native aggregate wall 2m15.16s / max RSS 3,055,752 KiB and
   sequential independent Python 1m51.63s / max RSS 3,380,012 KiB, on public
   ARM64 host only, not a phone benchmark. Same job binding, native FST1 parse/read lease/word timing,
   separate native Java ONNX, all scene-local stages and two FAS1 commits.
   Linux actual CT2 subprocess is the sole test transport substitute for Android
   JNI; no synthetic raw hypothesis. Independent pinned Python generation/DTW,
   word timing, ONNX mask and stable-ts stages; historical SRTStitcher only
   inside temporary independent QA oracle. Neutral licensed 66s repeated
   Google FLEURS fixture; not a universal ASR/acoustic accuracy claim.
   No physical S24 Ultra test or install-over signing claim.

## Next

Debug source integration and ARM64 host composition are now verified, not a full Fast preset. Keep the genuine Conservative source-boundary case and missing Japanese merge phases explicit. Proceed with independently faithful Classic Fidelity (different OpenAI Whisper/FireRedVAD path), pending device and signer validation, not a silent CT2 substitute or new stable APK. The current debug route still needs actual Android on-device QA; no signed release, final SRT or main merge was made.
