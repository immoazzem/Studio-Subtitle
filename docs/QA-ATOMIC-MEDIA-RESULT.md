# Crash-safe final media subtitle save on Android

This QA branch fixes the last two writes in the ordinary media transcription path, reached from both **Studio → Transcribe again** and **Queue → Run queue**. It does not change the recognizer.

Previously the worker wrote editable Japanese cues to their final file and then wrote the raw Japanese SRT. Android's per-file atomic writes did not protect the *pair*. A process death between writes left a new edit paired with the previous original, or a first result without any original. Queue's test for an existing result could accept half a save.

## What remains visible after an interruption

- **Before publication:** The old original, edits and independently saved English remain available and keep their revision relationship. A first attempt has no openable result. The recovery WAV remains usable for an explicit retry.
- **After publication, before a queue receipt:** The complete new raw/edited pair is available. The row reopens as **Interrupted**; **Retry → Run queue** records completion on the same row and project without decoding the already-committed pair again. English is not overwritten or silently relabeled: it displays as an earlier translation if its original Japanese no longer matches.
- **Storage:** The worker writes and verifies both track files in an inactive private slot. It syncs a one-byte selector and makes one same-directory atomic rename. Readers use only the selected slot, never a partial slot or a temporary selector. Two slots are reused. A legacy project has no selector and continues to read its original flat files. The first successful new media save switches it to the new layout; prior flat bytes are not deleted. Ordinary edits and portable backup use the selected track. A malformed selector or missing member of a selected pair fails closed rather than exposing an older file as current.

## Reproduction and evidence

- Cumulative base: `f38d231166c69aa3324ad69a8ae9716f4baaa38d`, the previously verified queue recovery checkpoint.
- Red: [`1e7db97`](https://github.com/immoazzem/Studio-Subtitle/commit/1e7db97439041874f8135320f12ccfab3cea05f5), [run 51903347413 / job 160471713133](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51903347413/job/160471713133). All four target PIDs were witnessed and force-stopped. Both precommit cases failed as expected: the first run exposed a result, and the rerun replaced the old edited cue (including its original ID) too early. Both postcommit controls passed.
- Tested source: [`2b874ddb8d272af38778d504ae4a726335812eeb`](https://github.com/immoazzem/Studio-Subtitle/commit/2b874ddb8d272af38778d504ae4a726335812eeb), [run 51904038610 / job 160473908261](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51904038610/job/160473908261). All **four** save boundaries and target PIDs were witnessed; all **four** fresh-process Android journeys passed. With the production catalog untouched, debug lint and **335 host tests passed, 1 skipped, 0 failures or errors** (336 total). The isolated app/instrumentation APKs also built. Standard public `ubuntu-24.04` runner only; no release artifact.

Each Android case uses a new disposable app data set and eight seconds of digital silence. Only the two model descriptors, a controlled three-response detector/decoder, and a pause at the exact named save step are substituted in the isolated debug build. The app's real file serialization, readback, persistence, queue and UI paths run normally. The external harness checks the old PID before `am force-stop`, confirms its disappearance, starts a different process and reopens the same data.

| Verified interruption | Fresh-process outcome |
| --- | --- |
| New queued item, after editable bytes are written but before raw/commit | No edited or raw subtitles advertised; explicit retry decoded the recovery WAV and opened exactly three matching edited/raw cues on the same project. |
| Manual rerun at the same precommit boundary | The prior manual cue and source ID, raw SRT bytes and English bytes were intact; English still matched. Explicit rerun produced the complete replacement pair and flagged older English. |
| New queued item, after commit but before receipt | Both tracks were already complete. Retry finished the same row and opened the same project with the decoder gates closed: no duplicate decode. |
| Manual rerun after commit | Exactly three matching raw/edited cues reopened, old English bytes remained and were marked stale. The real editor autosave callback persisted a new manual edit in the selected revision, then a second ordinary rerun atomically replaced the existing selector and preserved English. |

All four cases check the same source fingerprint, project ID and byte-identical 16 kHz mono recovery WAV on restart. Six additional host tests cover failed private writes, cancelled final publication, legacy/raw-only tracks, an existing edited revision, missing selected data, recoverable legacy Android edit backups and bounded two-slot reuse.

## Limits

This evidence is process death and retry on an **API 35 x86_64 emulator**. It is not an abrupt power-loss, filesystem corruption recovery, API 28 device, physical Samsung/ARM64, or real ASR accuracy test. Old flat projects that were *already* mixed by a previous build cannot be diagnosed or repaired from this change. Older app versions do not understand the new selector on downgrade. Other diagnostic/preview paths and external exports were not changed. No large model download, user media, signed update, release, merge or deployment.
