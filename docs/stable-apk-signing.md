# Stable Android APK updates

**Install-over on the Galaxy S24 Ultra is unverified.** Keep the existing app and its private data. Do not uninstall, clear data or try intermediate builds to test compatibility. A backup cannot make a differently signed APK an update.

The [unsigned ARM64 package](qa/cumulative-spoken-files-release.md) was `com.studiosubtitle`, **0.1.13 (versionCode 14)**. It was not installed or distributed. [Main at `7c952f1`](https://github.com/immoazzem/Studio-Subtitle/tree/7c952f1f248e56ab6bff3c22918185b3ca5f7213) and [QA product `7d43bd66`](https://github.com/immoazzem/Studio-Subtitle/tree/7d43bd66fe9ba182a44d40bfc32ab6456ca79c71) carry that same version; neither identifies the features or signer on an existing phone.

## What can be recovered

| Item | On a build with the control |
| --- | --- |
| Subtitle text | **Export → Save project backup** writes a new `.ssproject` for a project with editable cues. It keeps original Japanese SRT bytes when present, edited Japanese and any saved English, with exact cue IDs, order, millisecond boundaries and English revision. **Restore project backup** creates a new subtitle-only project without overwriting existing projects or needing the source media. The file is not encrypted. [Format and limits](PORTABLE-SUBTITLE-PROJECT.md). |
| Audio and video | Keep the original media separately; use **Export → Save recovered WAV** for extracted audio. The project archive includes neither, and it omits models, settings and job history. |
| Model weights | **Pipeline → Model backups** is separate. On the QA branch, Studio reopens the destination and verifies its size and digest before confirming the backup. No subtitles or audio are included. |

The main snapshot above lacks the project archive and the newer model-backup readback. **On an older installation, use only the controls actually present.** Individual Japanese/raw/English SRT and WAV exports, where available, are not a whole-project backup. If needed data cannot be exported, keep the installation intact.

Two separate Android Files tests passed on **API 35 x86_64**, not an S24: [project archive](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51811749013/job/160178126814) (restored twice after a clean test install; [prior intermittent failures](QA-PORTABLE-SUBTITLE-PROJECT.md)) and [model backup](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51800996474/job/160143952304) (7,877-byte synthetic weight, byte-for-byte restore). Neither tested an in-place update.

## Read-only acceptance checklist

1. **Installed identity:** With already-authorized ADB, run `adb shell pm path com.studiosubtitle`. Use `adb pull` on the reported `base.apk` path (without `package:`) to copy it locally. [`apkanalyzer apk summary <apk>`](https://developer.android.com/tools/apkanalyzer) gives package, versionCode and versionName; [`apksigner verify --verbose --print-certs <apk>`](https://developer.android.com/tools/apksigner) gives the public signer certificate SHA-256, **not** the APK file hash. No upload, key or password is needed.
2. **Signed candidate:** Check the same fields. Require the same package and signer, and a versionCode above both installed and highest distributed codes. A different signer requires separately verified [Android signing lineage](https://source.android.com/docs/security/features/apksigning/v3) valid for this upgrade on the target device. The single-key workflow does not produce or qualify rotation. Unknown or mismatched evidence means **hold**.
3. **Existing data:** Note project count, a known project’s raw/edited/English tracks where present (IDs, order, times), recovered audio and installed models. Keep that baseline private. A successful backup is not proof the installation will retain it.
4. **Handset evidence:** Acceptance needs a record from one owner-authorized in-place update showing that baseline survived, plus a transcription and readable subtitle export on the S24 using a shipped preset and its genuine weights. The [trained Tiny run](qa/trained-tiny-files.md) used a debug-only preset on API 35 x86_64, not a shipped model on ARM64. No intermediate or side-by-side install is needed for this read-only check.

## Owner setup for a separately approved stable release

The manual stable workflow verifies the actual APK signer and requires a versionCode above the configured last distributed code. Its artifact is not automatically published. Debug QA artifacts are not stable releases.

1. Create or designate your own long-lived PKCS#12 Android signing keystore.
   Keep at least one encrypted offline backup of the key and credentials.
   With the same PKCS#12 store/key password, repeat that value in both
   GitHub secret fields. Losing the signing key prevents normal updates to
   stable APKs that were installed using it.
2. In this repository's **Settings → Environments**, create
   `stable-signing`. Restrict deployments to exactly the protected `main`
   branch; use required reviewers where your GitHub plan supports them.
   Limit write access to the repository and review changes to workflows
   and build scripts before approving a production job.
3. Add environment secrets named `STUDIO_RELEASE_KEYSTORE_B64` (base64 of the
   owner's binary keystore), `STUDIO_RELEASE_STORE_PASSWORD`,
   `STUDIO_RELEASE_KEY_ALIAS`, `STUDIO_RELEASE_KEY_PASSWORD`. Use GitHub's
   secret-entry UI from a trusted machine. Never put any of those values in
   an issue, chat, commit, command argument, workflow log, or artifact.
4. Set environment variable `STUDIO_RELEASE_CERT_SHA256` to the public
   signer fingerprint. The owner can read it locally with
   `keytool -list -v -keystore <owner-keystore> -alias <owner-alias>`
   (password prompted), or `apksigner verify --print-certs <known-APK>`.
   Set `STUDIO_RELEASE_LAST_VERSION_CODE` to the highest already distributed
   versionCode, or `0` only if there are no prior distributions. The fingerprint
   and versionCode are not secret.

For each stable release, bump `versionCode` and set numeric `versionName` in
`app/build.gradle.kts`; run **Build stable signed APK** manually on main and
download **Studio-Subtitle-stable-signed-arm64**. Publish only the verified APK.
Update `STUDIO_RELEASE_LAST_VERSION_CODE` after distribution, not merely after
a candidate build. If verification fails, do not bypass it by uploading
debug output or changing the expected fingerprint without independently
checking the owner certificate. The stable job cannot fall back to debug signing.

The APK is built and checked before the signing secrets are provided to a separate step. The runner writes the keystore only inside its private temporary directory,
removes it when the signing step exits, and uploads only the verified APK.
Gradle caching is disabled in the stable job. Do not include or run unreviewed
code in that job.
