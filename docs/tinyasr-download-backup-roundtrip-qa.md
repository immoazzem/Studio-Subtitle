# TinyASR selected model download and SAF round trip — held at provider range request

**PARTIAL evidence; not a passing Android round trip.** The actual normal selected TinyASR ViewModel download action created the two intended real Android DownloadManager rows. An independent host offered both official pinned compressed bodies. After offering both complete responses, it received a Range request that the narrowly scoped one-GET test peer refused. The harness stopped before confirming Android finished, before the SAF picker, before offline restore, and before its negative restore or post-restore recognition checks. The app was not changed or promoted.

[One standard public CI 52871565502 / job 163678036851](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52871565502/job/163678036851) tested [13a7fe629f30b24c78ce0320d407a9c687ba1a61](https://github.com/immoazzem/Studio-Subtitle/commit/13a7fe629f30b24c78ce0320d407a9c687ba1a61), branch `qa/tinyasr-download-backup-roundtrip`; test tree `4e879757dfd8931135f0ae004eb37e96a8d7bd4c`. The entire app tree `b7080decb47428da3ac9eac8d48ae784c11923ae` is identical to the [initial accepted TinyASR Japanese proof](https://github.com/immoazzem/Studio-Subtitle/blob/43f42f33275a92c15dd73e495cbd23dfba8b9b63/docs/tinyasr-japanese-qa.md), including its production source.

## Exact origin and actual Android provider witness

The runner independently fetched the exact official Hugging Face revision `0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239` and checked both packed and inflated pins:

| Asset | Packed bytes / SHA-256 | Raw bytes / SHA-256 |
|---|---|---|
| ja.tzf.gz | 38,764,152 / a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7 | 43,302,166 / a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8 |
| silero_vad.onnx.gz | 1,936,861 / 4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13 | 2,204,103 / f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31 |

The two compressed files were not preinstalled, staged by adb, embedded in the APK, or uploaded as artifacts. The sole disposable catalog change routed these exact packed bytes to a local independently held HTTP peer; all other downloadable model URLs were blocked in the disposable APK. Only the original generated 96,080-sample (6.005 s) WAV entered via adb. The Android DownloadManager route was real, but the Android device was **not directly downloading from Hugging Face**: the runner's direct official download and the peer served-byte integrity are separate evidence.

The selected TinyASR normal download setup reached the following actual binder and durable SharedPreferences boundary. The strict host independently read the raw journal's two positive IDs and matched both real query rows and the fixed local stage URIs under the app-specific external `studio-models` directory.

| Asset | Actual Android row | Status | Android progress counter | App-observed staging dev:ino | Independently offered initial bytes |
|---|---:|---|---:|---|---:|
| ja.tzf.gz | 1 | RUNNING | 73,456 | 48:57382 | 1,048,576 |
| silero_vad.onnx.gz | 2 | RUNNING | 73,457 | 48:57383 | 1,048,576 |

The exact journal contained `ja.tzf.gz=1` and `silero_vad.onnx.gz=2`; raw SHA-256 `9b1c66a31d56409c644d9b73e402e6446ddc65bb2f334da1bba7346d566bf7a1`. URI, description, sizes, positive IDs and corresponding stage identities matched. The peer then completed offering both original full response bodies and independently hashed 38,764,152 + 1,936,861 = **40,701,013 bytes** with the exact packed pins above.

These are counts of offered bytes and Android's actual reported counters. They do **not** establish final independently read installed bytes. The host subsequently detected a request containing Range or If-Range, which the original deliberately narrow peer categorically forbade. Its actual offset, path, header combination and reason were not logged. The host failed on `AssertionError: HTTP peer rejected a request: ['range request forbidden']` while waiting for `download-complete`. No runtime rerun was attempted, and no conclusion was attributed to the product.

## Accounting and next bounded gate

- 3/3 overlay controls and 8/8 independent HTTP, pin, positive journal/row, and SAF-result marker host controls passed.
- Pristine unchanged app: 148 tests passed, zero failed, errored or skipped; lint completed. Disposable x86_64 TinyASR bridge's seven JNI exports and 16 KiB aligned ELF load segments were verified. Debug APK and real Android test APK compiled; model assets absent.
- Android instrumentation began, issued actual rows and held stage evidence, but did not complete. The harness stopped before install, offline transition, actual DocumentsUI read/write grant, real SAF backup/restore, three invalid SAF restore cases and post-restore recognition. These program steps are **planned/implemented test assertions**, not observations from this runtime.
- No artifacts, no merge, no release, no deployment, no signing, no physical S24 test.

**Next distinct diagnostic:** instrument the peer to log all actual request path, Range/If-Range headers, response position and connection boundaries. Maintain the exact strong object identity and bounded byte counts, allow only correctly matched in-bounds continuation, and reject changed origin, token/path, count or malformed range. Independently show installed file length and packed and raw SHA after genuine row settlement before releasing the offline SAF phase. Do not equate a full offered first body with a completed Android install or blindly claim provider duplication/corruption. Pause/Stop remains a separate later gate.
