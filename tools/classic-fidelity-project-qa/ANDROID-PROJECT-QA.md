# Fidelity Tiny: real Android project run

**Tested source:** [`71ef59d56e184d801a7526a5e2ab8dfe3c27d203`](https://github.com/immoazzem/Studio-Subtitle/commit/71ef59d56e184d801a7526a5e2ab8dfe3c27d203), branch `qa/classic-fidelity-debug-project-job`. The [debug project integration](https://github.com/immoazzem/Studio-Subtitle/commit/d560f37f36e0492cfe4f0d1ccd0ccddf57596273) is opt-in. The ordinary Fidelity preset, final subtitle export and release signing were not enabled.

## What ran

[Android API 35 x86_64 instrumentation, run 51750636372 / job 159982489321](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51750636372/job/159982489321) passed on the hosted emulator. Tests selected a project, tapped **Run Fidelity Tiny diagnostic** in the app, used its real background job and read back the private diagnostic. They did not substitute a recognition result. The Japanese speech fixture is 9 seconds; [source and model-hash verification](provision.sh). The APK contained no model files. Six small-model assets were supplied separately to the disposable debug install. No transcript, model, user data or APK is published as a release.

| Path | Observed result |
| --- | --- |
| New media project; no assets | Identified the missing encoder, created no result. |
| Editor of a saved project; wrong graph contents | Rejected the checksum, created no result. |
| Real audio, correct model graphs | Completed 1 scene / 2 groups, with 54 committed token IDs **by count**, 2 nonblank cues contained on the original 9,000 ms timeline and last cue ending at 8,980 ms. The diagnostic was not an export. |
| Cancel real rerun from the project | Cancelled after processing started; the previous diagnostic stayed byte-for-byte identical. Original saved project metadata, raw Japanese, edited Japanese and English files stayed unchanged. |

### Why an emulator run mattered

The normal Android package built successfully, but [the first real-input Android run](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51749776683/job/159979748185) exhausted the Java heap before transcription: a 198,775,608-byte allocation could not fit the 201,326,592-byte growth limit. The decoder file alone was 198,775,589 bytes. The fix streams each verified Whisper graph to a bounded private scratch file before ONNX Runtime opens it by path. The tested profile did not change. Completion/cancellation cleans up staging; integrity is checked on the same staged bytes that native inference opens.

[Normal ARM64 Android checks, run 51750636449 / job 159982489359](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51750636449/job/159982489359) also passed against the exact same source: debug unit tests, Android lint, debug APK assembly, and ARM64 native packaging checks (including 16 KiB alignment of the FireRed and Fidelity log-Mel libraries). That job built a phone ABI; it did **not** execute recognition on ARM64 Android. The Linux differential job in this run was intentionally skipped.

## Limits and next check

The Android result is not an exact token-sequence/text comparison and does not establish CER. The [94.5-second, eight-recording held-out differential](../classic-fidelity-decoder-qa/FIDELITY-HELDOUT-SCENES-QA.md) ran on **Linux ARM64**, not on an Android device. Next: run that same corpus through the Android project job, compare the actual token sequences, words and original-clock cues against the pinned reference, then test on an ARM64 Android runtime. No S24 Ultra performance, large-v2 accuracy, owner-signed package or in-place upgrade was verified. No new installation is requested.
