# TinyASR model backup save: host gate blocked at sandbox initialization

Branch: `qa/tinyasr-backup-save-host`. [Test commit](https://github.com/immoazzem/Studio-Subtitle/commit/07297918fc8f5ec18cb722b7e8f2dfd8eac256a2) `07297918fc8f5ec18cb722b7e8f2dfd8eac256a2`, parent `5be69963d8aadce570360ea14e40e0da5fe0ce10`. Production baseline `ce806c105ec622ccf80dca42595801b6d30629a0`; app tree `b7080decb47428da3ac9eac8d48ae784c11923ae`; `StudioModelBackup.kt` blob `80d024b4e511aebf5cf84256a11537294ad9ce96` unchanged. The older [restore-only host gate](tinyasr-restore-transaction-host-qa.md) remains separate; it did not prove backup creation.

## Observed

[One standard public ubuntu-24.04 job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53025617968/job/164189304077), run 53025617968, job 164189304077, attempt 1, **failed**. The app tree matched. The disposable build changed only the catalog's two compressed length/digest pairs in production source. Preparation generated opaque synthetic byte pins of 262,161 bytes each: Japanese slot `94d224bf83c4611a71254b9a82e077141c7cb331757d6950312a5555e8dd7287`; VAD slot `a7cbd69cb1adae35a923ceda806caad0209a6cc2ed1b90ff82f4ac8c137d188a`. Separately recomputed fixture hashes matched. No models or valid compressed archives were used.

The Kotlin host harness compiled. JUnit XML listed six failures, zero errors, zero skipped. All six failures report **Failed to fetch maven artifact org.robolectric:android-all-instrumented:9-robolectric-4913185-2-i7** during Robolectric sandbox initialization, with a nested HTTP I/O exception. The captured output does not establish the HTTP response code or cause. **Zero product cases reached their assertions, so no backup, provider readback, restore or data-preservation outcome was observed.** Actions artifact count: zero. No runtime retry, product modification, AVD, emulator, APK upload, signing, merge, release or deployment.

## Compiled checks, not runtime evidence

[Six-method source](../tools/tinyasr-qa/save/BackupSaveHostTest.kt), blob `042c140cf2c9a819eea46914f7223a9c67bea671`. These methods use the actual `StudioModelBackup.saveToFolder` service, a controlled document-tree provider and host files, not the Android picker or ViewModel:

1. Save both slots, read persisted provider files independently, compare bytes and digests, remove the installed source copies, then independently check both restored files.
2. Keep a case-insensitive pre-existing backup and create a distinct collision-suffixed file.
3. Inject an output failure after 123 bytes and check that only the newly created partial is removed.
4. Cancel after the complete provider output closes; check nonpublication and owned-stage cleanup.
5. Remove a source after listing it; separately test same-length source corruption.
6. Refuse rename and check that the original source and the unrelated provider partial remain intact.

A future gate should resolve the exact required host runtime as an explicit setup dependency, verify its identity and local availability, and distinguish setup errors from execution of the six cases. Do not interpret this dependency failure as a product defect or as proof that any control passed. Even a future passing host run would not qualify real DocumentsUI permissions, third-party provider semantics, actual weights or Samsung S24 Ultra behavior.
