# Balanced segment smoothing — Dec 24, host QA

Source/test checkpoint a88047f7d9e50877e61042600d8b13ee27c30885; all four files fetched back and matched tested bytes. Main unchanged.

Pure app-package Kotlin helper consumes the guarded allocation result and explicit absolute seek/last-speech seconds. Ports Faster-Whisper add_word_timestamps lines 1621–1698 (pinned ed9a06cd89a93e47838f564998a6c09b655d7f43, transcribe.py Git blob 51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558). Uses exact CPython round(value,2) semantics on IEEE binary64 with BigDecimal(double), HALF_EVEN and signed zero; applies absolute-offset first/second word after pause, measured boundary preferences, last speech update only for visible words. Retains input raw/adjusted/merged slot objects; no output clipping or fabricated timing.

## Verification
- Red identity shim: 4 of 5 new JUnit tests fail as expected; green 5 new plus 25 prior = 30/30 actual Kotlin 2.0.21 host JVM tests.
- Exact original Python AST duration+punctuation setup and complete segment loop, pinned NumPy 2.5.5: 357 synthetic cases (350 randomized) match final segment/word times and confidence IEEE-754 bits, text, and last speech. Includes empty/no-word segments, nonzero seeks, group crossings, pause and long word cases.
- Conditional parity: both use segment bounds initialized from actual absolute acoustic frames / 100.0. Upstream seek timestamp addition may differ by an ULP; not whole seek arithmetic parity. Some pathological upstream timings can remain invalid; export must reject or explicitly reconcile them, not claim usability.
- Reproduce using SmoothingParityCli.kt compiled with app sources and verify_smoothing_parity.py with the exact pinned upstream/transcribe.py.

## Next
Wire guarded native word result through actual seek/allocate/smooth to bounded SRT output using the existing Subtitle serializer; validate real audio-duration bounds, coverage, empty/overlap/gaps, monotonic timestamps and no silent text loss, preserve raw Japanese. Then verify actual neutral fixture inference and Android performance/signing. No APK, positive native ASR, device, production UI/job route, or release claim.