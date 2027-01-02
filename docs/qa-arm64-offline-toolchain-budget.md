# Ordinary ARM64 debug APK: exact offline prerequisites

**Blocked at preflight, not an app/test failure.** Exactly one standard public Ubuntu 24.04 runner, attempt 1, on branch `qa/arm64-offline-toolchain-budget`. Product `acd69c8230c536357c2a3770d61dbe64054e4865`; unchanged app tree `9899ebd00b7f46bf803b10e87d4fa1b826a61280`; tested QA workflow commit `8f62d76ac63c2742555e7b7fe7947e785d58cf84`. [Run 53236511898, job 164861671324](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53236511898/job/164861671324).

At 2027-01-02 02:34:19 UTC, Google’s official SDK repository XML returned HTTP 200 (395,387 bytes). Both Linux archive records matched the approved size and advertised SHA-1:

| Tool | Expected compressed bytes | Official metadata SHA-1 |
| --- | ---: | --- |
| CMake 3.22.1 | 22,308,647 | fd0a48b4a758310df8c7aa51f59840ed48fe7ed8 |
| NDK 27.2.12479018 | 663,987,688 | 090e8083a715fdb1a3e402d0763c388abb03fb4e |

Combined 686,296,335 bytes against a 1,000,000,000-byte cap. **Archive payload downloaded: 0 bytes**; these are metadata digests, not checksums of downloaded payloads. Neither exact package directory was present. Image `ubuntu24/20261129.29.1` listed CMake 3.31.5 and 4.1.2; NDK 27.3.13750724, 29.0.14206865 and 30.0.16248370. Platform 35 and 35.0.0 aapt, zipalign and apksigner were available. Workspace and temp had 91,097,829,376 bytes free; SDK 91,097,821,184 bytes, same ext4 filesystem. Space was not the stop condition.

The runner did not qualify a recorded acceptance of the exact license hash it compared (`android-sdk-license`, XML text SHA-1 `efa68a6b3c661d18699d5c026771d5911cdc2f83`). Nothing was accepted or written; this conservative check does not adjudicate license status elsewhere.

The build also independently lacked its local pinned CrispASR, llama.cpp and CTranslate2 checkouts, verified TinyASR source tar, Rust 1.91.1 and its ARM64 Android standard library, Gradle 8.11.1 completed wrapper, and the four sampled Gradle cache entries (Kotlin/Compose 2.0.21, AGP 8.8.2, ONNX Android 1.32.0). These are fresh job-local checks, not claims that no remote Gradle cache exists. No remote cache payload, native tree, Rust target, Gradle distribution or Maven artifact was fetched. No prior successful job's workspace was presumed persistent.

Exit 77 before compilation. No source change, package or inspection tests ran, no APK was built or distributed, and the run's artifact list is empty. The current source declares version 14 / 0.1.13-debug, API 28–35, ordinary ARM64 and default engine build tasks. Actual package manifest, JNI symbols, ABI, weight exclusion, signer and installed-device compatibility are unverified for this exact source. No device, emulator, merge, release, deployment or paid resource.

A useful next run needs a workspace with the exact source/tool/dependency inputs and recorded license acceptance verified first, or separate explicit scope for all missing inputs. Merely approving the two SDK archives again would not resolve this.
