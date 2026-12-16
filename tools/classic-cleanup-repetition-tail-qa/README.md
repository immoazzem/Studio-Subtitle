# Classic cleanup: repetition tail differential

Test-only reproduction of **layers 2 and 3** of WhisperJAV v1.10.4 `RepetitionCleaner.clean_repetitions`.
Pinned source commit `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`. The live Japanese Standard/SRT postprocessor calls the cleaner from `SubtitleSanitizer._process_content_cleaning` after hallucination removal and after the nine curated repetition regex substitutions. This probe starts **after** those substitutions. It does not implement the curated rules, hallucination dictionary, final file filter, or whole sanitizer; it is not called by the app.

- Only length >40 Python code points enters the generic pass. Try sizes 2..50 and only the first unit-width of *candidate* offsets, but find non-overlapping occurrences across the entire cue; they need not be adjacent. At least three occurrences, >=50% coverage. Highest coverage wins, strictly; ties keep the first (shortest size then lowest offset). Keep two units of size <=5, otherwise one; discard surrounding text exactly as upstream does.
- The final 200-code-point ceiling applies after generic reduction. At least 150 characters are required to adopt a punctuation cut, and a valid last Japanese period takes precedence over a comma, even if the comma is later. If neither qualifies, cut at 200. Python `strip` semantics, including controls and non-ASCII whitespace; whitespace-only direct input is returned unchanged by the upstream early exit.
- Normal short repeats and punctuation-only text are not changed by *this* stage; unrelated later stages may remove punctuation-only cues. A sufficiently long real refrain, repeated phrase, or long legitimate line **can** be shortened by the upstream heuristic. Preserve raw captions upstream of this opt-in cleanup; do not silently add this to a default preview.
- Exactly mirrors the audited tail within a test-only 4096-code-point envelope. It throws beyond that rather than approximating. Checks cancellation between motif widths. Production bounds/tests and Android execution have not been established here.

## Reproduce

Use the exact pinned checkout and Kotlin/JVM 2.0.21. From this directory, where `UPSTREAM` is the pinned WhisperJAV checkout:

```sh
kotlinc RepetitionTail.kt -include-runtime -d /tmp/studio-repetition-qa.jar
python3 oracle.py "$UPSTREAM/whisperjav/modules/repetition_cleaner.py" \
    "$UPSTREAM/whisperjav/config/sanitization_constants.py" \
    java -jar /tmp/studio-repetition-qa.jar
```

The oracle SHA-1-verifies both exact Git blobs, loads the real Python class and constants via its AST to avoid unrelated imports, and calls the original method with an empty curated pattern list to isolate the audited phases. All tests use neutral/artificial inputs and report only totals; text and original/modified change records are compared in subprocess memory.
