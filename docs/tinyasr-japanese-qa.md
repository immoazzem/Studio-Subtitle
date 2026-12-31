# TinyASR Japanese independent engine — initial native/Android qualification

**PASS for the isolated Japanese engine vertical slice, not a released APK.** Official pinned TinyASR Japanese and Silero assets recognized an original 6.005-second Japanese recording through the normal saved-project Android ViewModel transcription route. The result was published into the existing edited and raw Japanese tracks, exported as a valid timed cue, and a later same-size model corruption was rejected without changing those tracks or the recovered WAV.

[Standard public CI 52869412242 / job 163670784026](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52869412242/job/163670784026) tested [25816787ae05b5167556a66785c2626cb8c25911](https://github.com/immoazzem/Studio-Subtitle/commit/25816787ae05b5167556a66785c2626cb8c25911), branch `feat/tinyasr-japanese`, from actual existing main `7c952f1f248e56ab6bff3c22918185b3ca5f7213`. Tested tree `c4927bc8ebc22615e21e441acf645e33ab427e76`; app tree `b7080decb47428da3ac9eac8d48ae784c11923ae`; production source tree `cb605c0040b70fd599dd724216575a9076b66b3c`. No prior isolated model-pause QA source was brought into this branch.

## Exact implementation

- Select **TinyASR · Japanese** independently of 13 prior presets. Its own Silero VAD and fixed ordinary Japanese (`ja`, not `ja-Hira` or `ja-Kana`) language code; no FireRed, Whisper decoder or Chronos timing dependency.
- The [Apache-2.0 TinyASR source](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) is pinned to `c2e03f26442ab2e4b9e14c3919a85eede2f86d84` (C API v10). Source-only archive SHA-256 `c40ca232488a3f063734c837c55fb50e23e940532eec0c312bc6680f0ccb7009`. Rust 1.91.1, C API static library, C++ JNI, NDK 27.2.12479018. ARM64 and x86_64 links verified seven exported JNI entry points and 16 KiB ELF LOAD alignment. No model weights packaged.
- [Official Hugging Face model revision](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239`. Both compressed LFS assets and actual decompressed files were independently hashed locally and in CI:

| File | Exact bytes | SHA-256 |
|---|---:|---|
| ja.tzf.gz | 38,764,152 | a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7 |
| ja.tzf | 43,302,166 | a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8 |
| silero_vad.onnx.gz | 1,936,861 | 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13 |
| silero_vad.onnx | 2,204,103 | f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31 |

Combined download **40,701,013 bytes**; raw model files **45,506,269 bytes**. Unpacking copies and verifies the compressed origin before bounded verified expansion to an independently owned private temporary workspace. Peak temporary usage can exceed the raw-size total because the verified compressed staging copy and raw output coexist; the implementation requires conservative extra space. Raw files are not downloadable/backup assets. APK includes Apache license, Silero MIT license and source/training attribution.

The file session feeds bounded 32,000 samples at a time with native drain after each chunk and final flush; strict UTF-8 decoding, upstream word `join` spacing and bounded source-WAV times form ordinary subtitle cues. Recognition progress, cancellation/pause checkpoints and live finalized cues use the existing worker/job system; no partial cue list is passed to the final save. Existing edited track, raw SRT, translation and recovery paths remain shared.

## Actual evidence

The CI generated an original neutral sentence with Open JTalk packaged Japanese voice/dictionary and normalized the 96,080 samples to canonical 16 kHz mono signed PCM. No protected recording or native-generated fake text was supplied. Linux native file API emitted one text-bearing JSON piece. Native host contract passed eighteen non-frame-aligned silence pushes, empty input, finish/drain, model failures, invalid PCM and stale/invalid handles; it used the same bridge core as JNI.

The disposable API35 x86_64 Android test installed both independently verified compressed models and the original WAV as local fixtures (not precomputed subtitle output), disabled Wi-Fi and cellular data, selected the actual TinyASR preset, opened a saved audio project and waited for the ordinary start job to be accepted. It asserted actual TinyASR completion and saving stages in the job trace. The final marker:

```
TINYASR_JAPANESE_REAL_JOB_PASS cues=1 samples=96080 text=今日はいい天気です。明日は図書館へ行きます。
```

The exact spoken sentence was recognized. One valid timed persisted cue, raw Japanese SRT and ordinary edited SRT were checked; neither filename was manufactured by the harness. The complete original WAV was byte-identical after transcription. A deliberate last-byte modification of the synthetic installed compressed model, with its size unchanged, then caused the expected TinyASR digest verification error. Both prior tracks and original WAV remained unchanged; the test restored its own fixture byte.

**Accounting:** 148/148 app JVM tests, no failures or skips; debug lint, isolated x86_64 app and instrumentation APK compilation and no-weights inspection, one real API35 Android journey pass and zero uploaded artifacts. Independent local Kotlin catalog/timing/packing tests: 13 passed; actual original decompression checked; local real Rust host contract passed. The compile-only local Android media boundary was not claimed as inference.

Earlier hosted attempts: [52868261570](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52868261570) failed before source preparation at missing sdkmanager on PATH, corrected at `aebb1361cb66417fcb20b81dcdeb9b13c3cb14e0`; [52868358600](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52868358600) passed native speech, ARM64/x86_64 builds and all JVM/lint/compile steps but its Android assertion detected no cues. The Android gate was strengthened at the final tested revision to require a fresh admitted start rather than merely observing idle, assert native completion/saving phase trace and explicitly prove corrupt-model rejection. The same production source subsequently passed; the exact scheduling cause in the older failed run was not independently logged.

## Remaining acceptance work

This is not an Android DownloadManager live-download or SAF backup/restore round-trip witness; the model files arrived as verified QA fixture inputs. Processing Pause/Resume and Stop use existing checkpoints and the unpack cancellation test; an actual Android mid-decode pause/resume, Stop, crash and reopen still need dedicated acceptance. No physical Galaxy S24 Ultra inference, long-audio load, battery/memory/speed or real production ARM64 full APK combination test. The native alignment/accuracy shown here is one sentence, not an accuracy benchmark. Additional languages, release signing/data-preserving installation, and old model-download Pause remain out of scope. Main is unmerged; no deployment, release or artifacts.
