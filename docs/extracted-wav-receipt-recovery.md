# Saved WAV deletion and retry after an unavailable Music provider

A temporary MediaStore problem could make normal **Extract → Delete saved WAV → Delete WAV** report success without deleting the public file. Studio forgot which Music file it owned, so the file could remain after the app said it was gone. Retrying Save on the same temporary read failure could instead create a second copy. This was reproduced and corrected at the production helper boundary; it was not tested on an Android device.

| | Source / hosted evidence |
|---|---|
| Branch | `qa/extracted-wav-receipt-recovery` |
| Prior product | [`efef528fba6d9620ae3dac5687b25faf6449cbe8`](https://github.com/immoazzem/Studio-Subtitle/commit/efef528fba6d9620ae3dac5687b25faf6449cbe8) |
| Baseline observer, product unchanged | [`2f83b7f12523a32246f6da77359e8665b2df0b75`](https://github.com/immoazzem/Studio-Subtitle/commit/2f83b7f12523a32246f6da77359e8665b2df0b75), [run 53209830215 / job 164775865382](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53209830215/job/164775865382) |
| Corrected and tested product | [`acd69c8230c536357c2a3770d61dbe64054e4865`](https://github.com/immoazzem/Studio-Subtitle/commit/acd69c8230c536357c2a3770d61dbe64054e4865), app tree `9899ebd00b7f46bf803b10e87d4fa1b826a61280`, helper blob `6b3b01e683f985a0d1538f7278f5f88e1c1f3e38` |
| Corrected observer, same harness | [run 53209971532 / job 164776316362](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53209971532/job/164776316362) |

## Cause and change

The [Delete confirmation](https://github.com/immoazzem/Studio-Subtitle/blob/acd69c8230c536357c2a3770d61dbe64054e4865/app/src/main/java/com/studiosubtitle/MainActivity.kt#L382-L406) invokes the [ViewModel action](https://github.com/immoazzem/Studio-Subtitle/blob/acd69c8230c536357c2a3770d61dbe64054e4865/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L1340-L1349). It announces deletion only after `deleteSaved` returns normally. The old helper silently mapped a failed query, null cursor, and failure reading a cursor to the same null as a successful empty cursor. On Delete that meant removing the receipt without issuing a provider delete. On [Extract/Save](https://github.com/immoazzem/Studio-Subtitle/blob/acd69c8230c536357c2a3770d61dbe64054e4865/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L938-L953) it meant creating another public row despite the previous export still existing.

Only [StudioAutomaticAudio.kt](https://github.com/immoazzem/Studio-Subtitle/blob/acd69c8230c536357c2a3770d61dbe64054e4865/app/src/main/java/com/studiosubtitle/StudioAutomaticAudio.kt#L103-L127) changed in the product fix. A successful empty lookup still means the original row is gone. An indeterminate lookup now stops Delete or Save before clearing/replacing its receipt. Name-only display is still best effort and does not turn a confirmed publication into a failure.

## Evidence

Both standard Ubuntu jobs verified their preinstalled Kotlin 2.4.21, JDK 17, Python and Git before checkout. Neither job downloaded an SDK or Maven dependency, ran Gradle or an emulator, or uploaded artifacts.

The [host probe](../tools/tinyasr-qa/wav-receipt/WavReceiptProbe.kt) runs the complete, unmodified-as-checked-out production helper and the [verbatim Delete action](../tools/tinyasr-qa/wav-receipt/entry.py) in a synchronous controller shell. It first creates a receipt using the production save operation and resolves the published filename before injecting a one-shot fault. The check inspects the provider's stored bytes, mutation calls, receipt, action status, a separate source file and an unrelated public row; opened cursors must close. The file contains 4,197 neutral synthetic bytes; this tests receipt ownership and retry, not WAV encoding.

| Scenario | Original | Corrected |
|---|---|---|
| Confirm Delete; query throws, returns null, or cursor throws on first row | Each reported deletion, forgot the receipt, left the public bytes in place and issued zero deletes | Each reports failure and retains the receipt; after recovery a fresh helper deletes the original URI exactly once |
| Repeat Save on the same source under the same three failures | Each published a second file and replaced the receipt | Each stops before insertion; a healthy retry reuses the original, without publishing another file |
| Other five controls | Observed ordinary behavior | Confirmed-existing delete; confirmed-absent handling; refused deletion with successful retry; wrong project/mode protection; best-effort display and confirmed publication despite a name lookup failure |

**Baseline: 11 observations, including 3 false deletion reports and 3 duplicate publications. Corrected: 11/11 scenarios passed, 0 false deletion reports and 0 duplicate publications.** In both runs the source and unrelated bytes remained intact. Do not add the baseline observations to the fixed-product pass count.

Local source review was independent; no local Kotlin runtime tests ran because that computer lacked a compiler. Android Context, preferences and provider are host stand-ins, not real MediaStore, permissions, Compose or lifecycle. The prior combined project-storage/backup suites were not rerun on this new app tree. This does not verify interrupted device writes, signed install-over, a real picker, or Android/S24 behavior and is not a release. Next device check: with a separately authorized installation, use disposable media, observe the saved public file outside Studio, delete it from Extract, and independently verify target disappearance and preservation of a second unrelated file.
