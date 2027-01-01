# Backup save and restore: six API 28 host cases passed

On 2027-01-01 the [standard public Ubuntu 24.04 job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53166175176/job/164637644017) executed all six previously blocked backup-save tests on [QA commit 0f6558df13a75ff0b156da1edba662eb7803a749](https://github.com/immoazzem/Studio-Subtitle/commit/0f6558df13a75ff0b156da1edba662eb7803a749), directly above [product efef528fba6d9620ae3dac5687b25faf6449cbe8](https://github.com/immoazzem/Studio-Subtitle/commit/efef528fba6d9620ae3dac5687b25faf6449cbe8). The checkout verified the same app tree `1c2a3b8bc5b9244a30e3a0d2225652dc11d2b73d` for product and test commit and unchanged six-case harness blob `042c140cf2c9a819eea46914f7223a9c67bea671`. Only the QA workflow changed. In the disposable test build, two pins in StudioTinyAsrModels.kt were replaced with neutral 262,161-byte fixtures; no official weights were downloaded.

## Runtime prerequisite

Both original Maven Central instrumented JARs returned HTTP 206 for bytes 0–3, with ZIP signatures, expected Content-Range totals, and matching SHA-512 sidecars on a separate machine before the single CI push. The runner independently repeated the range check and qualified the full API 28 9-robolectric-4913185-2-i7 JAR (106,130,412 bytes) and API 35 15-robolectric-12650502-i7 resource JAR (199,527,464 bytes). SHA-512 matched the [previously pinned checksums](tinyasr-backup-save-runtime-preflight.md); both contained the expected class and resources. No cache candidate was used, no redirect, retry or mirror switch. The test JVM used this verified directory offline for its two SDKs. This establishes availability on this job, not registry uptime.

## What was exercised

At 16:31:18 UTC the JUnit XML showed **6 executed, 0 failures, 0 errors, 0 skipped**. Zero uploaded artifacts. Robolectric exercised the Android API 28 DocumentsContract / ContentResolver path with a file-backed synthetic provider and controlled free space:

1. Save two equal-length, distinct neutral models; verify progress; independently read the provider's bytes and hashes, delete both local fixture copies, restore both and compare to originals. This exercises the production saveToFolder and restore methods used by the user-facing model-backup commands. The independent provider read is a test assertion, not an added production readback.
2. A pre-existing case-insensitive filename collision preserved the original and used a suffixed name for the new copy.
3. An output provider error after 123 bytes closed and removed only the owned partial; installed bytes stayed intact.
4. Cancellation after the full output closed, before rename, removed only the owned partial.
5. Missing source failed before listing or creating a document; a same-length damaged source failed the digest check without publication.
6. A provider refusing rename did not publish a backup or leave the owned partial. The unrelated partial sentinel was preserved.

No defect reproduced in these cases. The prior HTTP 429 / zero-execution gate is superseded for this exact host path. The system picker, actual provider behavior and permissions, background jobs, S24, official model bytes, offline recognition following a real backup, and process death during a provider operation are not proven. Next: normal Android picker → save real installed model → independently read backup → restore → offline transcription on an authorized S24 or already-running AVD, without risking the only installed model copy. No build release, merge or deployment.