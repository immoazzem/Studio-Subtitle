# Media identity selection/history migration candidate

**Host migration-policy GREEN (13/13); actual Android integration remains unqualified.** No merge or product release.

- Original corrected product `acd69c8230c536357c2a3770d61dbe64054e4865`, app tree `9899ebd00b7f46bf803b10e87d4fa1b826a61280`: [confirmed RED](https://github.com/immoazzem/Studio-Subtitle/blob/2cb6558fe9051ae9b154f2537cd733fc77ce54d6/docs/qa-media-fingerprint-unreported-modification.md), 5/9 on changed-middle media.
- Parent candidate `164739e91476ee2ee0a6454a263bbf9d4290c6ae`, [17/17 streaming primitive](https://github.com/immoazzem/Studio-Subtitle/blob/87d0b876667290ca042fbf17a55c9a08ba5647e8/docs/qa-media-identity-strong-candidate.md).
- Isolated branch `qa/media-identity-selection-migration`, tested revision `fdf1cac85693078485ad3acc69a2cbe3db47ccba`, app tree `3c5497060c8361be21b407b4abb4e69325b22f13`. [Run 53291370385/job 165036339131](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53291370385/job/165036339131), 2027-01-02 11:32 UTC, standard public Ubuntu, preinstalled Kotlin 2.4.21/JRE 17.0.21.1. One job, zero artifacts; no model, full Gradle/SDK/toolchain/dependency acquisition, APK, phone, signing, merge, deployment or spending.

## New candidate implementation

- Picker and batch source call the same `selectMediaProject`, using the versioned strong identity seam for absent/zero/unusable modification tokens and the unchanged positive-metadata sample algorithm otherwise. `StudioMediaSelection.select` validates the candidate kind, uses the original project ID formula, rejects conflicting records, checks cancellation immediately before publication, and never writes an old weak key. Existing weak sibling triggers an explicit warning; batch reports affected selections with older projects preserved. Batch exact-ref cue lookup checks cancellation both before and after, then queue completion checks again.
- Weak/invalid history opens the existing saved record without invoking live provider verification or media playback. Strong history explicitly calls the full digest even if the provider now exposes a positive timestamp. Positive legacy history uses candidate metadata sampling and must match. Unavailable/mismatched/invalid identity becomes a saved-assets-only archive with a persistent warning. No legacy record is migrated, aliased, merged or deleted.
- Actual source changes gate normal processing and both Classic preview routes before any cached-WAV reuse/extraction, and block MediaPlayer opening through an explicit editor flag; archive UI retains saved-subtitle editing/export, raw Japanese, English and WAV routes when present. MainActivity warning and disabled source-run controls are source-reviewed only. A failed source revalidation keeps saved assets rather than overwriting them.
- The source verification asserts picker/batch/history, IO worker dispatch, store-save and batch-skip order, process/Classic source guards, editor playback flag and warning, and unchanged existing metadata enumeration/write and saved export functions. It does not execute those Android/Compose paths.

## 13 new independent host cases

Actual pure `StudioMediaSelection` and `StudioMediaIdentity` types compiled with sentinel host records. **13/13 passed, 0 failed, four simulated metadata publications.** No previous 17 cases were merely rerun.

- Missing/zero/invalid/negative weak tokens and malformed strong keys rejected as trusted identity; positive old format recognized.
- Strong reselect gives distinct project and explains older project retained; same strong content reuses only exact selected ID; changed strong input forks another distinct record. Old .json, edited/raw/English cue and WAV bytes unchanged.
- Existing positive-metadata project ID exact; weak identity cannot be passed off as the positive candidate. Foreign ID collision rejects without writing.
- Cancellation before metadata callback/lookup and after cue lookup rejects completion; no unintended write or acknowledgement.
- Weak archive history never calls provider, old assets intact. Strong history requests full identity, not new date-only fingerprint. Mismatch/unavailable provider archives, and actual cancellation propagates.
- Progress label reports MiB, bounded known percent, and indeterminate unknown length.

## Remaining acceptance gate

The host tests use synthetic record callbacks and provider-selection results. They do **not** prove actual history navigation, UI visibility, real Android URI/descriptor semantics, playback lifecycle, process death, or behavior of project storage across Android I/O failures. Kotlin 2.0.21/AGP application compilation is unverified. Candidate should remain isolated until Android compilation and a real-provider/user-flow gate confirms an old weak record is visible/exportable, a new selection keeps separate identity, and archived playback/processing truly stays disabled. Confirm warning phrasing for optional saved tracks, readable layout, and queue notice; unknown-length cap currently 64 GiB only in QA candidate, and cancellable progress on genuinely large media is not qualified. Source can still change after verification before actual playback/extraction (TOCTOU); positive-but-stale provider timestamps are not solved by the deliberately unchanged sampled positive route. Binding live extraction/playback to verified content or explicit user action needs device/provider evidence, not a silent weak-ID migration.
