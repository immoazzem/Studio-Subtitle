# Combined storage regression on the corrected product

This checks what a saved project actually shows after interrupted legacy writes and a killed recognition rerun. It is a **host** result, not a handset, install-over, or release certification.

- Reviewed and tested product: [`efef528fba6d9620ae3dac5687b25faf6449cbe8`](https://github.com/immoazzem/Studio-Subtitle/commit/efef528fba6d9620ae3dac5687b25faf6449cbe8); unchanged app tree `1c2a3b8bc5b9244a30e3a0d2225652dc11d2b73d`, production `StudioJobs.kt` blob `981d584bb4baab0a1a7aa322acada1ff0bbbea7b`.
- QA branch `qa/tinyasr-combined-storage-regression`, [tested `8546b4bcaa74a7d45129da60e6371ff30a8eb964`](https://github.com/immoazzem/Studio-Subtitle/commit/8546b4bcaa74a7d45129da60e6371ff30a8eb964), tree `d4c9cb745e44a5aaa28afa03466df6ea922954c4`. The four added files are the workflow and host tests; no app source or original pins changed. The later documentation-only proof commit is not another candidate.
- [Single standard public CI run 53152826115, job 164595649670](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53152826115/job/164595649670). No mirror was added or switched. Before dispatch, an independent read from the cloud computer got HTTP 200 and parsed project XML for all 48 exact Maven Central POMs previously rate-limited on another runner. This runner separately checked five public Maven Central POMs plus the app's Android Gradle plugin POM at Google; availability is specific to that run.

## New combined failure boundary

The [seed and cold reader](../tools/tinyasr-qa/combined-storage/CombinedCold.kt) use the unmodified production `StudioStore`, real reads, writes and renames, a verified upstream [Android 9 AtomicFile](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-9.0.0_r1/core/java/android/util/AtomicFile.java) in the seed JVM and [Android 15 AtomicFile](https://github.com/aosp-mirror/platform_frameworks_base/blob/android-15.0.0_r1/core/java/android/util/AtomicFile.java) in separate later JVMs. Directory/context, logger and other Android plumbing are host substitutes.

The seed deliberately leaves backup-only project metadata and incomplete edited, English and raw base files beside their different committed backups. Before a killed writer can proceed, the [supervisor](../tools/tinyasr-qa/combined-storage/supervise.py) verifies the exact new edited and raw texts in the inactive slot, the old or new selector and pending-file state, and the child's acknowledged PID. It signals only this launched child. A different process opens the project and checks exact edited cues, byte-exact raw, old English and its freshness, metadata, unrelated cues and an audio-byte sentinel.

| Killed when | Reopened selector | Edited / raw result | Prior English |
| --- | --- | --- | --- |
| Before first selector rename | legacy | 2 old edits / 1 old raw | current |
| Before replacing an active selector | a | 2 old edits / 1 old raw | current |
| After real rename, before writer returns | b | 2 new edits / 3 new raw | stale |

The new edited and raw tracks deliberately differ in both text and count. Every reader also tested fully valid, unpublished English JSON in two modern layouts: a first-write `.new` is not displayed; a replacement `.new` cannot displace the committed English bytes.

## Hosted evidence: all five groups passed

| Group on the corrected product | Result |
| --- | --- |
| Original-pins ordinary host suite | **148/148**, no failures/errors/skips |
| Prior ViewModel notification/late-recognition-failure controls | **4/4**, no failures/errors/skips |
| Ordinary rerun and editor; uninterrupted Store controls | **1/1**, including old open raw descriptor across reuse, precommit cancellation, explicit empty/raw-only, unchanged raw after manual edit, and damaged-selector rejection |
| Normal ViewModel/JNI rerun with a scripted recognizer and independent cold open | **3 acknowledged writer SIGKILLs; 3/3 surviving cold-reader tests** |
| Legacy recovery and combined interrupted-legacy/kill gate | **8/8 legacy cases**, including two stores at a metadata write; **3 further acknowledged writer SIGKILLs and 3/3 surviving cold readers** |

The previous 156 successful host checks (148 + 4 + 1 + 3 ordinary cold readers) **were rerun on this exact corrected app tree**. The intentionally killed writers are not passes. Do not add independent local repeats to hosted totals. Zero uploaded artifacts. The workflow's disposable focused build substituted only synthetic recognition weights and a scripted endpoint; the ordinary 148-test suite used the unaltered product pins.

| Family | Before first selector | Before replacing a selector | After replacing it |
| --- | --- | --- | --- |
| Composed real-framework Store gate, killed writer → cold reader PID | 2673 → 2692 | 2730 → 2749 | 2787 → 2806 |
| Ordinary ViewModel gate, killed writer → cold reader PID | 3192 → 3383 | 3576 → 3767 | 3959 → 4209 |

The ordinary ViewModel reads returned 2 edits/1 raw, 2/1, then 3/3; all kept the recovery WAV, English, metadata, legacy bytes and neighbor. The composed cases returned the distinct values in the table above. All six hosted writers were externally stopped at the armed publication point, not by throwing from application code.

## Independent evidence on the cloud computer

Kotlin 2.0.21, Java 21, the same source-verified Android 9/15 implementations, an actual Linux file system, the same checksum-pinned JSON parser, and real child JVMs. The corrected product passed **8/8** legacy cases including the simultaneous metadata writer/list reader. The new combined gate had **3 acknowledged SIGKILLs and 3 successful, different cold readers** (writer → reader PIDs `182→201`, `238→257`, `295→314`). In a separate negative control, the historical `b94cedf8f94fc4ae50d878132894b3607590b064` Store failed **6/8** old recovery cases, and its reader failed exactly at library enumeration with the composed backup-only fixture, before any added kill. These local observations are not additional CI test counts.

## Source audit and limits

The [legacy metadata list and identical-reimport check](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L173-L193) recognize committed metadata backups; [reimport](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L275-L281) preserves prior edits. The [selector and fixed-slot storage](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L128-L151) require exactly one valid tag and both selected files; malformed or incomplete selections cannot silently fall back. The [raw source for export/cleanup](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L260-L270) is opened while its selection is pinned. Ordinary and queued recognition share the [pair publisher](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L229-L239); the queue skips projects with saved cues.

English is [its own AtomicFile](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L241-L258), not part of the Japanese selector. Project open [loads English and compares its original Japanese revision](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L507-L516). Production project opens and translation run under the [single active work gate](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L416-L432) of the application-owned controller; English is [written before the UI reports success](https://github.com/immoazzem/Studio-Subtitle/blob/efef528fba6d9620ae3dac5687b25faf6449cbe8/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L1298-L1313). Bare `StudioStore.loadEnglish`/`saveEnglish` do **not** supply a shared cross-caller English lock. This is not a guarantee for independent concurrent English writers/readers or for multiple Android processes.

No real model inference, APK installation, Android process death, provider/picker, OS reboot, power-loss/parent-directory durability, or S24 behavior was established. The host uses synthetic data and scripted recognition where needed. Next device boundary: a supported install-over on an already authorized device/AVD, then ordinary library open, identical subtitle reimport and a picker export checked by an independent reader. No release, deployment, merge, signing, spending, or settings change.
