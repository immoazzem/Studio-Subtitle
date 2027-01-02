# Saved WAV and project recovery on the corrected product

This is a **host-only pass** for two different storage paths on the same Studio build candidate. A temporary failure reading the public WAV receipt did not falsely report deletion or create a duplicate. An interrupted project save reopened with either the previous subtitle pair or the new pair, never a mixture. The public-provider scenarios and the project-store scenarios use separate synthetic fixtures; this was not one Android end-to-end session.

| Identity | Evidence |
| --- | --- |
| Product | [`acd69c8230c536357c2a3770d61dbe64054e4865`](https://github.com/immoazzem/Studio-Subtitle/commit/acd69c8230c536357c2a3770d61dbe64054e4865), repository tree `8e01d1d3d15b029b3d29533a434885c3c47c73b3` |
| Product on the tested commit | `app` = `9899ebd00b7f46bf803b10e87d4fa1b826a61280`; `app/src/main` = `e50977633f74cf3b8758a20da4d0ef43ba161863` |
| QA branch and tested commit | `qa/wav-and-project-storage-host` / [`22663d158aec66b0b1828db35d4a9c903f820493`](https://github.com/immoazzem/Studio-Subtitle/commit/22663d158aec66b0b1828db35d4a9c903f820493), repository tree `664e4e845e6c853a294632cec79bf6aa91568649` |
| Hosted run | [53223320260 / job 164818923672](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53223320260/job/164818923672), standard public Ubuntu 24.04, successful first attempt, zero uploaded artifacts |

Comparing all app blobs with the [previous product](https://github.com/immoazzem/Studio-Subtitle/commit/efef528fba6d9620ae3dac5687b25faf6449cbe8) found exactly one changed file: `StudioAutomaticAudio.kt` (corrected blob `6b3b01e683f985a0d1538f7278f5f88e1c1f3e38`). `StudioJobs.kt` is still `981d584bb4baab0a1a7aa322acada1ff0bbbea7b`. This QA commit added only seven workflow/test files. The WAV harness, both platform-source preparers, the legacy cases, the cold reader, the supervisor and the rename observer match their previously tested blobs. The storage launcher differs from its prior version only in its exact required app-tree hash.

## Fresh results, not carried-forward counts

- **11/11 saved-WAV scenarios.** The [Extract confirmation and ViewModel action](./extracted-wav-receipt-recovery.md) were checked at source. The synchronous host shell executed the exact Delete action and the complete production helper. A thrown query, null cursor, or cursor-read failure retained the original receipt; a subsequent healthy Delete removed the intended row. Under the same three failures, a repeated Save did not publish another file; a healthy retry reused the original. Zero false deletion reports, zero duplicate publications. The independent source and unrelated public row were unchanged.
- **8/8 legacy Store checks.** These included discovering a project with backup-only metadata, identical subtitle reimport without overwriting edits, preferring committed raw over a partial base, handling committed empty raw, rolling back partial cues/metadata, ignoring unpublished raw, and a library listing concurrent with a metadata writer.
- **3/3 fresh, independent cold readers after real process kills.** The [supervisor](../tools/tinyasr-qa/combined-storage/supervise.py) waited for the exact child to acknowledge its publication point and inspected on-disk candidate text/selector before killing that writer. A different JVM opened the actual Store from disk. The three deliberately killed writers are not tests passed.

| External stop point | Writer → reader PID | Cold result |
| --- | --- | --- |
| Before first selector publish | 3026 → 3045 | Legacy: old edited (2), old raw (1), English current |
| Before replacing an active selector | 3083 → 3102 | Slot A: old edited (2), old raw (1), English current |
| After real selector rename, before return | 3140 → 3159 | Slot B: new edited (2), new raw (3), prior English correctly stale |

All three readers checked exact edited cues, byte-exact raw, restored metadata, a cached-audio sentinel and a neighboring project. Valid but unpublished English did not replace committed English. The storage seed used upstream Android 9 AtomicFile and the succeeding processes used Android 15 AtomicFile on the host file system. Android framework plumbing, the public WAV provider and preferences were host substitutes; no live provider was contacted.

## Inputs and boundaries

Before launch, an independent read from the cloud computer got HTTP 200 for all three small original inputs and checked their pins. The runner separately verified its installed Kotlin 2.4.21 and JDK 17.0.21.1, then downloaded and checked the same files once: Android 9 AtomicFile (10,733 bytes, Git blob `cf7ed9b0566dd22dc14314e206861f4e1f5ed059`); Android 15 AtomicFile (13,313 bytes, blob `36800eac254d79cfce7f52604029024f1c6e8649`); and Android JSON (18,279 bytes, SHA-256 `dfb7bae2f404cfe0b72b4d23944698cb716b7665171812a0a4d0f5926c0fac79`). No SDK, toolchain or model was downloaded. No Gradle build was attempted.

The [156 ordinary/ViewModel host checks](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53152826115/job/164595649670) and [six model-backup-save checks](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53166175176/job/164637644017) ran on the **previous** app tree, `1c2a3b8bc5b9244a30e3a0d2225652dc11d2b73d`. They were **not** rerun here; a single small JSON download is not evidence the full Gradle/Robolectric dependency set is available.

Still unverified here: normal Compose operation, real MediaStore/SAF, Android process death or reboot, signed install-over, playback/recognition, and S24 behavior. The useful device check is a separately authorized installation with disposable media: Extract a WAV; verify its bytes with an independent reader; delete it through Studio; recheck the target, an unrelated Music file and the original source. No merge, release or deployment.
