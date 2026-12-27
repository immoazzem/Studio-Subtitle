# Ordinary Whisper: exact whole-cue nonverbal stage

On an isolated QA branch, compare the ordinary Turbo/Large/Kotoba post-stitch path against pinned WhisperJAV v1.10.4. The intended change is limited to its strict whole-cue nonverbal stage after within-cue repetition. Do not add prefix, phonetic, name, apology or sound-alphabet guesses or change the model track.

- [ ] Reproduce via Home → Transcribe saved audio using six neutral timed native responses. Include a true lone token, a word containing it, a doubled acknowledgement and an apology with a surname.
- [ ] Run the independent upstream file filter and verify the Android fixture against the pinned bundled strict list, repetition, and later filters. Compare all ten tokens, the actual punctuation set and near-misses across ordinary vs excluded recipes.
- [ ] Verify a first result with no display cues remains raw-exportable, and the same outcome on a rerun does not replace earlier Japanese or English.
- [ ] Run the complete host suite, debug lint and the three API 35 project journeys, with no weights, external storage destination, artifact or release.
