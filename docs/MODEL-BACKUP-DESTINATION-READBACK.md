# A model backup is the file you can restore

Studio previously checked the bytes read from the installed model as they were sent to a chosen folder. A document provider can accept that write but return different bytes from the final file. In that case Studio would say the model was backed up when it was not.

## User flow

1. With a model installed, open **Model backups**, choose the model and pick a folder outside the app (for example, a subfolder in Documents).
2. Wait for **Model backup saved**. Studio checks the installed bytes, closes the write, and streams the final document back from the provider. Both size and digest must match the same built-in trusted model. The second half of progress is the saved-file check. No model is uploaded by Studio.
3. After reinstalling, choose **Restore model files** and select the saved model. Studio checks it before installing it; a modified file doesn't replace an installed model. Saving/restoring models does not export your subtitle projects.
4. If a save fails or is interrupted, **keep the installed copy**. Retry in a local folder. Only this attempt's new document is eligible for cleanup. Providers can refuse deletion, and an app killed mid-write cannot guarantee that it removed a partial/unconfirmed backup. A filename alone is not proof of a completed backup.

## Scope and validation

The QA job uses a synthetic catalog of tiny byte fixtures; no actual models, credentials, media, or inference are used. The instrumented fault provider covers truncation after rename, same-length substitution, unreadable bytes and a wrong pre-existing document ID. The system Documents picker tests select a local folder, uninstall the QA app and restore the synthetic asset in a clean install. Neither cloud-provider durability nor device-specific S24 behavior is established by the emulator.

## Observed on 2026-12-25

- Base: paired-track proof `04f973d43dc282189b06dc2f59aaae3f715f0b47`.
- **Before:** [red Android run 51800272960, job 160141629686](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51800272960/job/160141629686) at `b44ea66fa1ca1979fa1d50309ff8aed23d96c418`. The provider truncated the named document by one byte. The app returned success anyway; the assertion “mismatch in the provider's final document must not report success” caught it.
- **After:** [green Android run 51800996474, job 160143952304](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51800996474/job/160143952304), tested source `50b2505595413267d57b71fa02229d36994c8434` on `qa/model-backup-destination-readback`. API 35 x86_64, normal 192 MiB heap. Lint and debug app/test builds passed; full JVM suite 317 total, 316 passed, 1 skipped, 0 failed/errors.
- Nine Android test methods passed in separate instrumentation processes. Seven use a fault-injecting Android test provider: truncated publication, wrong bytes/unreadable publication, existing-ID alias, cancellation, corrupt restore with installed copy untouched, colliding filenames and cold restore. Two use **the actual system Documents picker and local external storage**: export a 7,877-byte synthetic model, uninstall the QA app, reinstall it, assert that both the private marker and internal model are gone, reselect the folder, restore and compare every byte. This is a real clean-install boundary; the fault-provider test separately exercises a force-stop.
- The injected model catalog exists for tests; production defaults to the official catalog. No model weights, native inference, cloud providers or physical S24 testing were involved. No release, signed update or merge was produced. Project/subtitle portability is a separate task.
