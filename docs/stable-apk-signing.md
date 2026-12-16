# Stable Android APK updates

Android accepts an update when the application ID, signing certificate, and
version are compatible. The stable workflow keeps `com.studiosubtitle`, requires
one persistent key, verifies the actual APK signer, and rejects a versionCode
that does not exceed the configured last distributed versionCode. The GitHub
artifact is not automatically published.

Existing debug-signed builds are not guaranteed to share a certificate. If your
installed APK has a different certificate, Android will reject the first
stable APK as an update. Do not uninstall the old APK just to try a build. Export important SRT and WAV files first. Full project backup is not available, and model export only works in builds that already have that feature. Uninstall can delete private app data. After the
first stable install, keep the same key and increment versionCode for each
new stable release. The normal **debug QA** workflow is for testing only; do
not distribute its artifact as a stable release.

## First owner setup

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
