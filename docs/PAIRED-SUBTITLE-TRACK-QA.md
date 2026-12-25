# Paired Japanese and English subtitle projects

**Scope:** a saved track can be translated without running speech recognition again. This QA branch covers saved subtitle files and saved media projects. It is not a new runtime/model or an end-user release.

## What changes for the editor

- Import an SRT and edit your Japanese text. **Save original Japanese SRT** retains the exact imported bytes (encoding, line endings, numbers, and untouched text). **Save Japanese SRT** exports the edited track. Reimporting the same document does not replace your edits.
- **Translate to English** reads that project's saved Japanese cues, not the original media or the raw source. Completed English is saved separately. Both SRT tracks keep the same cue sequence and exact millisecond boundaries, even when cues overlap or appear out of chronological order. Existing explicit numbers, including leading zeroes and repeated labels, are kept as written. Unnumbered input gets unused numbers on import. Overlapping cues in a saved media track use the same positional numbers for both exports.
- Editing Japanese after translation keeps the previous English and labels it as such. A corrupt provider response, a Japanese revision change, or interruption before English publication must not replace the previous track. Saves acknowledge verified atomic writes.
- Legacy subtitle-only projects retain their edits. Reimporting the identical original document can restore raw bytes and original labels when every original boundary still matches its saved row. No guessed IDs or raw data are retroactively invented. Legacy English is retained and can be regenerated against the new identified revision. A different URI/changed source is a distinct import under the existing project-identity rules.

## Why device testing mattered

Passing JVM tests did not mean the translator could run on Android. The shared validator contained an unescaped closing brace in its ASS-style rule. The host Java regex engine accepts this spelling; Android ICU rejects it during class initialization, even for an ordinary Japanese sentence. The app previously reported that failure as a native-library problem. The rule now escapes both literal braces; non-native component initialization errors are no longer mislabeled as ABI errors. The device test retains the old pattern as a negative control and checks that the corrected validator still rejects styled input before invoking the provider.

## Verification boundaries

The Android test provider translates two neutral original Japanese sentences deterministically through the real translation validation and project save path. It is injected only by instrumentation; production still constructs the native offline translator. The saved media-origin fixture is seeded through the ordinary store; it is not an ASR accuracy test. SAF callbacks receive local test URIs. SubRip import, the Compose editor and Translate action, disk persistence, and cold app restarts are exercised; system picker navigation, real-model translation quality, S24 hardware, signed install/upgrade, and storage-hardware power loss are not certified. No model downloads, real user files, or network translation are used. Other formats and Classic cleanup exports retain their distinct format/cleanup semantics.

## Evidence

The real pre-fix Android run [51792941782 / job 160118297343](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51792941782/job/160118297343) exported the imported numbers 09001 and 7 as 1 and 2 after reopening the project.

The intermediate Android [run 51793390419 / job 160119723520](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51793390419/job/160119723520) passed the source-number regression, then failed on the real editor Translate action with the misleading native-engine error. The host ICU-76 comparison independently returns U_REGEX_RULE_SYNTAX before escaping the closing brace and U_ZERO_ERROR after.

**Passing source:** [fa3b554cd96948f64c2de2a6625f7356d3643277](https://github.com/immoazzem/Studio-Subtitle/commit/fa3b554cd96948f64c2de2a6625f7356d3643277). [Run 51794148012, job 160122147797](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51794148012/job/160122147797) passed on an Android API 35 x86_64 emulator (192 MiB Java heap). This branch descends from the [verified demux/autosave checkpoint](https://github.com/immoazzem/Studio-Subtitle/commit/b9a52c132baeeac9e2aec18cfc515fb3d8c711c9); main and releases were not changed.

1. Android ICU rejects the previous expression, accepts the corrected validator, translates plain Japanese via the deterministic provider, and rejects styled input before the provider is called.
2. Import → reopen → Japanese export preserves the original SRT numbers and order; raw UTF-8 BOM/CRLF bytes compare equal.
3. The real Compose edit dialog and **Translate to English** button work after deleting the UTF-16 source document. Japanese and English retain labels 09001 and 7 at 2501–4007 ms and 1027–3113 ms respectively. Context follows file order; raw bytes stay identical.
4. A cold process reopens both tracks, exports all three SRTs, marks the previous English stale after an edit, and refuses a translator response with a mismatched identity without losing the previous English.
5. Reimport restores provable legacy IDs without overwriting Japanese edits; mismatched boundaries are left alone.
6. A seeded saved **audio** transcription with unavailable original media translates without ASR. An independent edit of the saved Japanese during retranslation prevents publishing an English track for the wrong revision.
7. The runner **force-stopped the Android app after one replacement cue had been translated into memory**. A fresh process verified the last complete English, current Japanese, exact source IDs/boundaries and original UTF-16 bytes; no partial replacement was published.

All seven Android checks passed; the deliberately interrupted instrumentation is a separate setup step. Lint and app/instrumentation debug builds passed. Host unit suite: **313 total, 312 passed, 1 skipped, no errors/failures**. This is a QA branch checkpoint, not an S24 install or a real Hy-MT2 model inference result.
