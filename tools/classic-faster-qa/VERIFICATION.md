# Classic Faster native input check: verification, 2026-12-24

Reviewed application source: [`123a68be`](https://github.com/immoazzem/Studio-Subtitle/commit/123a68be1509349b5ef7552bce2bcb99e0977bab). This is a **preflight only**, not a Faster transcription, S24 Ultra measurement or release. [Android CI](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51580044663).

**Hosted Android result:** run [51580044663, job 159419576479](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51580044663/job/159419576479) passed on the exact source above: debug unit tests, lint, APK assembly, ARM64 native optimization, and packaging checks for the CT2 bridge, WhisperSeg and translator. Standard public Ubuntu runner. No emulator/physical-device run, artifact upload or signed release was requested by this QA workflow.

## Reproduced behavior

- Before the change, the app had no Faster input planner or project action. Five new entry/packing tests could not compile against the missing interface. On the implementation, all six focused JVM tests passed, including the 53-case upstream differential. Consecutive source ranges, silence, strict 30 s packing, >8 windows, post-rollover source data, cancellation, and incomplete/out-of-order streams are covered.
- Negative control: in an uncommitted host-only copy, substituting Balanced's 400 ms silence/100 ms pad profile made **2 of 6 tests fail**. The two-island case incorrectly chose [8640,22080),[54720,73280) instead of [3840,26880),[49920,78080), and the long oracle failed closed. The reviewed QA source was not modified by this check.
- A second test ran the **actual app-source** `StudioSileroV6Ort.scan` → `StudioSileroV6Spans` → `StudioClassicFasterPlan` on a Linux JVM with the matching 1.32.0 CPU ONNX runtime and the verified 1,249,744-byte VAD. It compared 37- and 256-frame delivery, then independently ran the pinned upstream Python `SileroVADModel`, `get_speech_timestamps` and `collect_chunks` on the same PCM. No decoder or 3 GB speech weights were loaded, copied or fetched.
- Existing licensed neutral Japanese FLEURS sample (Google Research, CC BY 4.0; Float32 PCM SHA-256 `826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd`): both implementations returned **121,216 of 144,000 samples**, one window, CRC32 `c364af67`, original speech spans [22784,88832), [88832,106240), [106240,144000).
- Rollover fixture: repeat that identical recording six times, append 5,000 / 6,900 / 8,800 / 10,700 / 12,600 zero samples between copies, no final pad. No new speech was generated. Both paths retained **758,752 of 908,000** source samples in one batch containing two decoder windows: offset 0 / count 465920 / CRC32 `83c99f96`; offset 465920 / count 292832 / CRC32 `79de648b`. All eighteen source spans matched. This is an input boundary test, not six independent utterances or a transcription-quality measure.
- A decoder-window CRC covers the raw little-endian float values actually supplied, not the textual list of ranges. Tested source files and model are not published here. Proof helpers: `ClassicFasterRealInputCli.kt` (app runtime, reads only), `real_input_reference.py` (independent pinned Python oracle) and `generate_oracle.py`.

## How to repeat

Compile `ClassicFasterRealInputCli.kt` with the source commit’s `StudioClassicFasterPlan.kt`, `StudioSileroV6Frames.kt`, `StudioSileroV6Spans.kt` and `StudioSileroV6Ort.kt` against `com.microsoft.onnxruntime:onnxruntime:1.32.0` (desktop JVM) and Kotlin 2.0.21. Pass the verified Silero file and 16 kHz mono little-endian Float32 file; the program prints counts and window CRCs only. In Python, with NumPy and onnxruntime 1.32.0:

```sh
python tools/classic-faster-qa/real_input_reference.py /path/to/pinned/faster_whisper/vad.py /path/to/silero_vad_v6.onnx /path/to/fixture.f32
```

The source hash is checked by the reference helper; the model digest is `914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9`. No speech checkpoint is needed.

## Next gate

Implement and validate **batched** CT2 generation for the pinned large-v2 bundle with the actual stable-ts parameters, then check original-time restoration, stable-ts silence adjustment and WhisperJAV Japanese regrouping before exposing a Faster transcription preset. Do not feed these windows to the Balanced sequential decoder as a substitute. Android device execution and install-over are separate checks.
