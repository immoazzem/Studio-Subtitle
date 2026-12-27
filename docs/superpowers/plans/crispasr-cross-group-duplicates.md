# Ordinary Whisper cross-group duplicate-run implementation plan

**Goal:** Port the first post-stitch cleanup stage for the ordinary Turbo, Large and Kotoba recipes without changing the raw Japanese track or applying Classic's unrelated timing and text stages.
**Reference:** WhisperJAV v1.10.4 at 18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c: `whisperjav/crispasr/cleanup.py:SrtCleanup._merge_duplicates`, `config/sanitization_constants.py:CrossSubtitleConstants`, and `pipelines/crispasr_pipeline.py:EngineRow.cleanup`.
**Architecture:** Keep model packets, spoken-line assembly and pre-cleanup previews untouched. Share only the existing Classic sequential-duplicate algorithm, preserving the original row type and first text. Apply it before the ordinary track's existing filters after all VAD chunks.

- [x] Run the unmodified production source through Home → Transcribe saved audio, six neutral packets and a real project save. Verify six unmodified raw records. Reproduce three repeated display lines surviving where the pinned Python stage gives one.
- [x] Check exact boundaries: a pair is not a run, 0 or 599 ms qualifies, an overlap or 600 ms breaks a run, a text change breaks a run, and only whitespace at the edges is ignored.
- [x] Enable the duplicate stage only on the three matching ordinary rows; restrict the change to final display results. Keep Anime/Chronos, Classic's separate pipeline, live cues, and raw records out of scope.
- [x] Rerun all JVM unit tests and lint on the unmodified catalog and the focused Android test on standard public CI. Record exact red, green, counts, and limits. No weights, releases, signing keys, published build artifacts, or device claims.
