# Balanced sentence-boundary duration adjustment — Dec 23, host QA

Source and regression checkpoint e21357ac03f52e21e9f14530b53e2e358b3e3a37. All four files fetched back and matched tested bytes. Studio main unchanged.

Pure app-package Kotlin helper ports Faster-Whisper add_word_timestamps lines 1593–1617, pinned ed9a06cd89a93e47838f564998a6c09b655d7f43 / transcribe.py blob 51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558. Computes median of nonzero word durations, caps at 0.7 seconds, applies twice-median threshold after first slot, tests current sentence-end punctuation before previous slot, preserves measured word/time/confidence and keeps adjusted Double seconds without premature rounding. No general clipping or invented boundaries.

## Verification
- Actual Kotlin 2.0.21 identity shim red: 2 of 5 new JUnit tests failed as intended (zero median and incorrect long-word handling).
- Green: all 20 JUnit tests (5 new, 15 earlier punctuation/word/CTA1/native guards); 411 exact timing/median IEEE-754 comparisons to actual original Python AST loop with NumPy 2.5.5, captured immediately before genuine punctuation merge. Includes 400 deterministic random legal 20ms-aligned sequences and explicit empty, zero, even/odd median, threshold, current/previous punctuation, cap, first-slot cases.
- Re-ran previous independent punctuation oracle: 219 matched exactly.
- Reproduce with DurationParityCli.kt compiled with app Kotlin sources; run verify_duration_parity.py from a directory with pinned upstream/transcribe.py and pass java classpath and com.studiosubtitle.DurationParityCli.

## Limits and next
This is an isolated helper, not yet wired to native jobs, Android build, positive model inference or export. Next combine duration-adjusted slots with punctuation text/token IDs, preserve measured/raw words, allocate words to measured timestamp-token subsegments by text token counts (explicitly handle boundary-straddling groups). Port remaining first/last-word and previous speech heuristics, round exactly as upstream, prove bounded original-timeline SRT output with neutral input before runtime and signer validation.