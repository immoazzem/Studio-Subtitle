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

## Hosted gates (pending)

1. Full Android test/lint/assemble + existing 16 KiB ARM64 ABI/no weights
   verification on this branch. No new signer or release.
2. Actual cache-only standard public ARM64 Linux host composition using
   existing verified 3.09 GB model cache; exact file SHA checks, no weights
   download/artifact. Same job binding, native FST1 parse/read lease/word timing,
   separate native Java ONNX, all scene-local stages and two FAS1 commits.
   Linux actual CT2 subprocess is the sole test transport substitute for Android
   JNI; no synthetic raw hypothesis. Independent pinned Python generation/DTW,
   word timing, ONNX mask and stable-ts stages; historical SRTStitcher only
   inside temporary independent QA oracle. Neutral licensed 66s repeated
   Google FLEURS fixture; not a universal ASR/acoustic accuracy claim.
   No physical S24 Ultra test or install-over signing claim.
