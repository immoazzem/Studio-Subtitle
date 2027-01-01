# Corrected product: normal ARM64 debug packaging qualification

**Blocked before Gradle, not an application failure.** The normal ARM64 debug APK for the corrected product was not built or signed. Do not infer install-over compatibility, recommend installing, or use an older inspection as the result for this revision.

- Branch: `qa/tinyasr-corrected-arm64-package`
- Product: `efef528fba6d9620ae3dac5687b25faf6449cbe8`; runner verified app tree `1c2a3b8bc5b9244a30e3a0d2225652dc11d2b73d`.
- Tested QA-only revision: `dba852e0fab15f94f70731a26f0e2b0ed8a42f7f`. Exactly one new branch-specific workflow; unchanged product.
- [Standard public Ubuntu run 53180795337, job 164683848398](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53180795337/job/164683848398), attempt 1. The four original-origin POM GETs at 18:29:48 UTC on 2027-01-01 returned HTTP 200, valid project XML: Kotlin Gradle plugin 2.0.21 (13,199 B), Compose compiler plugin 2.0.21 (5,206 B), AGP 8.8.2 (12,006 B), ONNX Android 1.32.0 (1,520 B). This is a four-POM connectivity sample, not complete dependency resolution.
- Android 35 platform and required 35.0.0 build tools passed the file checks. Next check failed: `cmake/3.22.1/bin/cmake` absent, exit 77. NDK binary and free space checks were not reached. The runner image is `ubuntu24/20261129.29`; its [published image manifest](https://github.com/actions/runner-images/blob/ubuntu24/20261129.29/images/ubuntu/Ubuntu2404-Readme.md) lists different Android CMake/NDK versions. [Prior full packaging log](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51982802987/job/160722975305) on the same named image shows installation of CMake 3.22.1 for different product source, not an already-equipped runner.
- No compiler, native source, model, AVD, signer inspection or device ran; GitHub reported zero artifacts. No second CI run or SDK download was made.

## Independent source-only checks

The compare from the prior isolated Android witness `25816787ae05b5167556a66785c2626cb8c25911` to the corrected product changes just `app/src/main/java/com/studiosubtitle/StudioJobs.kt` in the app subtree. Seven independently read blobs match on both revisions: app Gradle, manifest, native CMake, native ASR bridge, TinyASR export map, TinyASR source preparation and TinyASR Android build script. This distinguishes unchanged declarations from inspecting an actual packaged binary.

- Default Gradle config: `com.studiosubtitle`, version code 14 / debug name `0.1.13-debug`, min API 28 / target 35; ordinary build ARM64 only. x86_64 is a separate TinyASR-only emulator configuration, not an expected shipping ABI.
- The ordinary native graph declares TinyASR plus the existing ASR (Whisper/Chronos JNI), Classic CT2 and text translator; Japanese TinyASR uses a pinned source-only archive. The [prior engine witness](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52869412242/job/163670784026) built both TinyASR ABI bridges and packaged an isolated x86_64 emulator app, not this full candidate.
- Normal binary manifest, actual ABI/JNI contents, absence of weights/unwanted files, signature, installed-S24 match and device operation remain unverified. No known public certificate establishes the identity of MH's installed app. Next useful build needs an independently qualified standard runner/workspace with Android CMake 3.22.1, NDK 27.2.12479018 and enough workspace. No unchanged retry, broader toolchain acquisition, signing, release, deployment, or APK upload.
