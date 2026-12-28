# Cumulative qualification: unsigned ARM64 package and saved-audio subtitle exports

**Accepted for two distinct boundaries only:** a normal unsigned ARM64 release build, and a saved project’s timed/raw Japanese subtitles exported through Android Files on an x86_64 emulator. The release APK did not run in the emulator.

[Run 52174614005](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52174614005) passed both jobs. Both checkout logs resolve to [`95ef84f007cb37ee68cba29df6b59cb20beeb20f`](https://github.com/immoazzem/Studio-Subtitle/commit/95ef84f007cb37ee68cba29df6b59cb20beeb20f); the last product change is [`7d43bd66fe9ba182a44d40bfc32ab6456ca79c71`](https://github.com/immoazzem/Studio-Subtitle/commit/7d43bd66fe9ba182a44d40bfc32ab6456ca79c71). The [difference](https://github.com/immoazzem/Studio-Subtitle/compare/7d43bd66fe9ba182a44d40bfc32ab6456ca79c71...95ef84f007cb37ee68cba29df6b59cb20beeb20f) is confined to QA workflow, instrumentation, fixture staging and documentation. The release job used a separate clean checkout, not the emulator’s modified fixture tree.

## What the release job inspected

[Packaging job 161337525799](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52174614005/job/161337525799) built pinned native sources and ran `:app:testReleaseUnitTest :app:lintRelease :app:assembleRelease` with the build cache disabled. The release test reports show **302 cases, 301 passed, 1 skipped, 0 failures, 0 errors**. The four ordinary spoken-line, duplicate-run, within-cue repetition, and exact whole-cue suites each executed.

| Property | Measured result |
|---|---|
| APK | `com.studiosubtitle`, version `0.1.13` (code 14), minimum API 28, target 35; non-debuggable, unsigned, `arm64-v8a` only |
| Run-local file | 88,859,117 bytes; SHA-256 `a2828b25edc2b12eb6ad3a73a67fc88488db947483590a405f9c4425624e28b3` |
| Native closure | 9 ARM64 libraries; APK 16 KiB ZIP alignment and all nine ELF alignments checked. 36 project DEX native declarations matched ARM64 exports. WhisperSeg termination wiring and the detector/translation control signatures were checked. |
| Isolation | Spoken-line and parked-download production markers were present. Named QA-only URLs, test classes and loopback configuration were absent. The unsigned-signature check was expected to fail verification. No workflow artifacts were uploaded. |

## What the person using the app actually did in the test

[Android job 161337525391](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52174614005/job/161337525391) ran one [instrumented journey](https://github.com/immoazzem/Studio-Subtitle/blob/95ef84f007cb37ee68cba29df6b59cb20beeb20f/app/src/androidTest/java/com/studiosubtitle/PipelineLiveCueJourneyTest.kt) on API 35 x86_64 with a 192 MiB app heap. It opened a saved project, tapped **Transcribe saved audio**, then **Export → Save file** and **Save Raw Japanese SRT**. For each export, the test used the system Files picker’s visible Save control and read bytes back from the resulting provider document.

Input was an eight-second synthetic 16 kHz mono WAV. Only test model descriptors and neutral native VAD/recognition response packets stood in for trained inference. The pinned upstream Python reference separately produced 16 expected cues from 13 groups; the three Android input packets did not encode expected display cues.

| Provider file | Checked UTF-8 result | Cue IDs and times (ms) |
|---|---|---|
| `Morning QA.ja.srt` | 221 bytes, SHA-256 `e5a2d1eb52b3e1c2a662b2c07d982dd87efd8d3eede5548a2157c71875f5a2a1` | 1: 1000–1120; 2: 1280–1420; 3: 3000–3150; 4: 3220–3370; 5: 4910–5570 |
| `Morning QA.raw.ja.srt` | 152 bytes, SHA-256 `6f99646c571ca9b5df495afb94bb530f4e777fdf94c213a936b05702fc6af09c` | 1: 900–1560; 2: 2900–3550; 3: 4900–5580 |

The editable export kept **「風。」** and **『雨？』** as independently timed lines. The raw export kept those lines together in the original segment. The two distinct documents were read again after both saves and still matched their expected bytes; reopening the private store confirmed the saved cues and raw track were unchanged and no English track had appeared.

## Which branch history this covers

At the checkout snapshot, **76 of 85 other QA branch tips** were ancestors of [the pre-gate evidence commit `28b534d9`](https://github.com/immoazzem/Studio-Subtitle/commit/28b534d988846686401ca2ec66d2bd9f5442d914). The job also checked 28 explicit baseline/feature/evidence ancestors. Independent GitHub commit comparisons confirmed the 76 included tips, the nine divergent exceptions and all 11 post-previous-gate checkpoints, including the decision **not** to enable automatic strict filtering. Ancestry is not a claim that every prior test ran again.

The nine separate diagnostic tips were `balanced-export-cue-order`, `balanced-export-timing-gate`, `balanced-host-long-run`, `balanced-large-v2-arm64-smoke`, `balanced-large-v2-host-int8-result`, `balanced-large-v2-precision`, `classic-fidelity-firered-host-qa`, `classic-fidelity-multiscene` and `faster-mel-arithmetic-study`. Eight had no branch-side delta in the checked production/build paths. The remaining tip, `balanced-large-v2-arm64-smoke`, changed only [a CMake smoke executable](https://github.com/immoazzem/Studio-Subtitle/blob/50a5d2d8633463ba87601582bde2a49d7763b046/app/src/main/cpp/classic_ct2/CMakeLists.txt) behind an OFF-by-default option and `EXCLUDE_FROM_ALL`.

## What still blocks release acceptance

There is no installable download from this run. It did not verify the installed app’s signer or version, an owner-signed in-place update preserving data, real-model recognition, or physical S24 Ultra runtime, memory or thermal behavior. The next release evidence is [update-signature compatibility](../stable-apk-signing.md) and an explicitly authorized [device acceptance run](../device-acceptance.md) with real audio and appropriate model weights, not a repeat of this emulator fixture. The [earlier cold download-recovery evidence](model-download-cold-selection.md) remains separate; this did not add manual byte-preserving model-download Pause/Resume or enable strict filtering.
