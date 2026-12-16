# Classic cleanup: complete repetition cleaner differential

Test-only reproduction of the pinned WhisperJAV v1.10.4 `RepetitionCleaner.clean_repetitions`: all nine curated substitutions in original order, generic repetition fallback and the 200-code-point ceiling. The live Japanese `SubtitleSanitizer._process_content_cleaning` invokes this cleaner after hallucination filtering. This is not hallucination filtering, the final file cleanup, whole sanitizer parity, or Android runtime verification.

- Capture/replacement order comes from the original Python AST. The original regular-expression library is Python `regex`, not `re`; this oracle deliberately pins `regex==2025.11.3` and checks VERSION0 (upstream did not pin this dependency). Unicode Letter/Number and White_Space ranges are frozen from the oracle, not inferred from the local JVM or Android Unicode version. The generator checks regex whitespace equivalence against all scalar positions. The final Python strip separately includes its control ranges.
- Both sides perform greedy non-overlapping substitutions across the whole cue. The differential compares the final cue plus each change's kind and exact before/after text, in order. It does not reproduce Python logging, confidences or metadata strings. Neutral Japanese and synthetic punctuation, supplementaries/new Unicode, count boundaries, mixed repeated content, and 4096-code-point stress cases are exercised. Five additional isolated-rule rows cover a pattern that the earlier greedy kana rule can preempt; they are not evidence the entire sequence reaches every stage on ordinary text.
- Exact upstream heuristics can alter legitimate repeated Japanese, or cut a real long cue; keep this out of default previews and keep raw captions available. No partial guard workaround: tests explicitly refuse input above 4096 scalar values, and cancellation is checked between substitutions and in the generic loop, not inside an individual regex operation. Phone performance, Android ICU parity and an app route still need verification.

## Reproduce

Use the pinned checkout `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`, Python 3.12 with `regex==2025.11.3`, JVM and Kotlin 2.0.21. The CPython 3.12 manylinux x86_64 wheel used in this run is SHA-256 `a12ab1f5c29b4e93db518f5e3872116b7e9b1646c9f9f426f777b50d44a09e8c`. From this directory:

```sh
set -e
source_file="$UPSTREAM/whisperjav/modules/repetition_cleaner.py"
python3 generate_curated.py "$source_file" >/tmp/studio-curated-generated.kt
cmp CuratedRepetition.kt /tmp/studio-curated-generated.kt
kotlinc CuratedRepetition.kt ../classic-cleanup-repetition-tail-qa/RepetitionTail.kt \
  -include-runtime -d /tmp/studio-full-repetition-qa.jar
python3 full_oracle.py "$source_file" \
  "$UPSTREAM/whisperjav/config/sanitization_constants.py" \
  java -cp /tmp/studio-full-repetition-qa.jar com.studiosubtitle.classicqa.CuratedRepetitionKt
```

WhisperJAV's original regular expressions remain under the included upstream MIT notice.
