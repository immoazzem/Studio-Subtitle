# Balanced punctuation merging — Dec 23, host QA

Source/test checkpoint a875bc892e36066607531b63e2f7397faee8787c; all four files fetched and matched local tested bytes. Studio main remains unchanged.

## Scope
Pure app-package Kotlin port of Faster-Whisper's pinned merge_punctuations (ed9a06cd89a93e47838f564998a6c09b655d7f43, transcribe.py lines 1910–1941, Git blob 51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558). It retains empty slots and their measured timing/confidence, merges only text/token IDs, uses the exact upstream default punctuation strings, Python Unicode strip semantics and substring membership (including empty strings), operates on a copy, and propagates cancellation.

## Verification
- Red identity shim: 2/4 JUnit failures for chained punctuation and Python whitespace/substring behavior.
- Green: 4 new JUnit + 11 existing native guard/alignment/word grouping tests = 15/15, actual Kotlin 2.0.21 JVM compilation.
- Independent oracle executes the original pinned Python function (AST, no rewritten model). 219 deterministic cases, including empty/single, chained punctuation, Japanese quote defaults, multi-character substring, ASCII and Unicode whitespace, and 200 random sequences. All 219 matched slot text, token IDs, measured start/end and confidence exactly.
- Host-only reproducer: compile PunctuationParityCli.kt with app sources; run verify_punctuation_parity.py from a directory containing upstream/transcribe.py and pass java classpath + com.studiosubtitle.PunctuationParityCli.
- No Android Gradle suite, positive native ASR, app UI/jobs, subtitle file export, S24 test or signing claim. This isolated transformation is not yet in the guarded native job path.

## Next
Apply the pinned sentence-boundary duration adjustment before punctuation merging, then token-count-based segment allocation and cue export. Keep measured and adjusted timing distinguishable. Verify a real neutral clip and signed ARM64 update before release.
