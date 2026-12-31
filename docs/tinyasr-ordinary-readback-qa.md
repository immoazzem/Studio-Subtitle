# TinyASR: 3,079-byte host readback at the app's actual model path

[Public standard Ubuntu run 52909295755, job 163802592077](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52909295755/job/163802592077) passed on `qa/tinyasr-ordinary-readback`, tested [22afb39984a9981490f35d9b024f0d0027f10aa0](https://github.com/immoazzem/Studio-Subtitle/commit/22afb39984a9981490f35d9b024f0d0027f10aa0). The entire app tree remains `b7080decb47428da3ac9eac8d48ae784c11923ae`. QA-only Kotlin was added only to a disposable instrumentation build. No model download, DownloadManager transfer, picker, backup, recognizer or physical phone was involved.

## Real Android 15 witness

The ordinary production `StudioStore.models` directory resolved to `/storage/emulated/0/Android/data/com.studiosubtitle/files/studio-models`. The actual app process (UID 10209, PID 2112) created one file, `qa-ordinary.bin`, from a host challenge, and synced it. Directory device:inode **43:57391**; file **43:57392**, **3,079 bytes**. A missing sibling gave numeric errno **2 (ENOENT)** from the app's `Os.stat`.

| Host probe via adb shell -T run-as com.studiosubtitle | Result |
|---|---|
| id -u | 0, UID 10209 |
| Original ls -1A, then explicit /system/bin/toybox ls -a -1, both with original trailing slash | Both exit 1, no stdout, stderr: `ls: /storage/emulated/0/Android/data/com.studiosubtitle/files/studio-models/: Permission denied` |
| Explicit toybox stat on that directory and on the existing file | Each exit 1, no stdout, path-specific `Permission denied` |
| Explicit toybox cat on existing file and missing sibling | Each exit 1, zero bytes, path-specific `Permission denied`; the shell result cannot distinguish absence from existence here |

A second target-app instrumentation process (PID 2388) passed no seed to the reader. Its plain `/system/bin/sh` child opened the actual source as stdin, recorded UID **10209** and opened fd **43:57392:3079**, and ran `cat` on that fd. The missing-path child control exited 1 with zero bytes and `No such file or directory`. The original directory and file identities still matched. The host decoded the child stream from the instrumentation status message and compared **every byte** to an independent host oracle: **3,079 bytes / SHA-256 `92d3ea58500cf29f1ae62c636b6d09cbf2725d06f79520e59bfbdd6bbf670895`**. No source copy, replacement path, elevated adb or storage permission was used.

**Interpretation:** Matching Linux UID alone did not give these two readers the same observed access on this emulator. The exact `ls` command failed with explicit stderr here. This does not establish the cause of the [earlier uninstrumented failure](tinyasr-verified-sdk-range-qa.md) or distinguish specific Android policy/mount mechanisms. Only a 3,079-byte record crossed this transport. An instrumentation status message is **not** a proven model-sized byte channel.

## Run integrity and boundaries

- API 35 Google APIs x86_64 r09: one official full HTTP 200; 1,738,815,903 received bytes; Google manifest SHA-1 `0103e6dab21290c4b9d16550a3ce99476f884eef`, measured SHA-256 `c67b9ba0ff5bc0eb6d046871bfa228af14d4d47b02f0cdae94f048e511b7566e`. All 29 member CRCs passed, 3,754,673,936 bytes inflated. The exact verified file was installed before the one device run.
- 4/4 stream oracle controls (correct, truncated, altered, stale seed), 4/4 archive controls, both debug APK builds, two independent one-test instrumentation invocations passed. No full app suite was claimed for this diagnostic.
- [Initial pre-emulator run 52909017793, job 163801704968](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52909017793/job/163801704968) at `18bd28cd8b0c771f96af8134a4ea197bd5854c97` rejected the new branch before the SDK archive request. Its guard still required the previous exact branch. The identical assertion was independently reproduced from the guard; substituting only the intended QA ref admitted the matching simulated event and still rejected private and wrong-ref controls. The correction changed that pinned ref and its workflow path filter, not the verifier or device logic. No runtime retry.
- Both runs published zero artifacts. No product/settings/signing/permissions changes, merge, release, deployment or spend.
- Next: qualify a bounded chunked streaming transport with a multi-chunk synthetic fixture and opened-file identity before another full model/picker run. The 40,701,013 installed model bytes, SAF and S24 remain separate unverified gates.
