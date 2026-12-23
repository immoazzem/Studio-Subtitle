# Balanced word-to-segment allocation — Dec 23, host QA

Source/test checkpoint f73f8417f653b0cd8db053c6171a4255628dd637; fetched and matched all four files to local verified bytes. Main unchanged.

App-package isolated Kotlin helper combines previously verified duration-adjusted raw slots and punctuation-merged text/IDs. Mirrors pinned Faster-Whisper add_word_timestamps (ed9a06cd89a93e47838f564998a6c09b655d7f43, transcribe.py blob 51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558, 1621–1646) before rounding/smoothing. Whole merged word stays in earlier segment when crossing; desktop resets saved token count for each segment, so later segment may have fewer/no visible words. Explicit requested/consumed offsets, signed token delta and boundary flag, retains all raw measured word/time/confidence and adjusted Double seconds. Fails closed if segment text token IDs differ from raw IDs (including unfinished tail), merged text/IDs are lost/reordered, or leftover slots have nonempty content. Zero-token emptied slots preserved in full slot list.

## Verification
- Actual Kotlin 2.0.21 red identity shim: expected failures 4 of 5 new JUnit tests. Green 5 new + 20 previous = 25/25.
- 257 cases against original Python pinned setup loop (NumPy 2.5.5, actual merge_punctuations) and inner while AST, with 250 deterministic random legal sequences and explicit cross-segment, empty segment, trailing zero-token slot and multiple-segment cases. Exact slot text/token IDs/adjusted timing IEEE bits, assigned slot ranges, visible texts, and requested/consumed counts. The comparison intentionally excludes rounded absolute output and remaining segment heuristics.
- Reproduce by compiling AllocationParityCli.kt with app sources, running verify_allocation_parity.py with pinned upstream/transcribe.py and JVM classpath.

## Next
Implement actual subsegment time offset, Python-compatible centisecond rounding and first/last-word/previous-speech adjustments (1648–1698); retain distinct raw/adjusted data, then drive a bounded SRT output path from the guarded Balanced decode/seek, and verify neutral audio with real inference. No Android Gradle suite, positive native ASR, UI/job wiring, S24/device/signing or release claim.