# A model backup is the file you can restore

Studio previously checked the bytes read from the installed model as they were sent to a chosen folder. A document provider can accept that write but return different bytes from the final file. In that case Studio would say the model was backed up when it was not.

## User flow

1. With a model installed, open **Model backups**, choose the model and pick a folder outside the app (for example, a subfolder in Documents).
2. Wait for **Model backup saved**. Studio checks the installed bytes, closes the write, and streams the final document back from the provider. Both size and digest must match the same built-in trusted model. The second half of progress is the saved-file check. No model is uploaded by Studio.
3. After reinstalling, choose **Restore model files** and select the saved model. Studio checks it before installing it; a modified file doesn't replace an installed model. Saving/restoring models does not export your subtitle projects.
4. If a save fails or is interrupted, **keep the installed copy**. Retry in a local folder. Only this attempt's new document is eligible for cleanup. Providers can refuse deletion, and an app killed mid-write cannot guarantee that it removed a partial/unconfirmed backup. A filename alone is not proof of a completed backup.

## Scope and validation

The QA job uses a synthetic catalog of tiny byte fixtures; no actual models, credentials, media, or inference are used. The instrumented fault provider covers truncation after rename, same-length substitution, unreadable bytes and a wrong pre-existing document ID. The system Documents picker tests select a local folder, uninstall the QA app and restore the synthetic asset in a clean install. Neither cloud-provider durability nor device-specific S24 behavior is established by the emulator.
