# Balanced app mapped fractional-frame correction — Dec 24

Bounded debug QA route, not a released preset. The actual VAD can stop at arbitrary
sample positions. Pinned Faster-Whisper ed9a06cd89a93e47838f564998a6c09b655d7f43
feature_extractor.py (blob cfa3aee28bb2e6d08793d32d2dbd66190ce12415) uses
160 sample padding, centered STFT, discards the last column; transcribe.py
(blob 51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558) subtracts the one excess
feature frame. Content frame count is floor(realSamples/160). Pinned VAD
(blob 318583843df53dc878e95c4cc9cdd3c24bb0b17e) permits exact source end.
Existing Android JNI already accepts arbitrary PCM sample length, reports
floor(input.size()/160), and performs computational zero-padding internally
to 30 seconds; no native code change or synthetic speech addition needed.

Removed the blanket pre-model rejection of non-frame-aligned mapped speech.
A final window now reads *all real samples*, including any 1–159 extra samples,
without padding the original source or the speech map. The native model alone
performs its existing computational padding. Progress/committed timing count
whole 10ms frames; cue timestamps are restored against the original map and
remain under the original source-duration limit. No cue is extended/clamped.
A terminal maximum-size input cannot contain a further fractional frame:
if the measured seek would skip it, fail INCOMPLETE rather than truncate.
A remaining <2 measured-frame stride is likewise still INCOMPLETE (DTW can't
provide reliable timing). No partial SRT is published. These are deliberately
retained limits, not full desktop VAD or arbitrary-tail parity.

Red before change: exact old source, JUnit 4.13.2, Kotlin 2.0.21: new app-job
fractional-tail and compacted-gap tests both failed (COMPLETE vs INCOMPLETE).
Green: 11/11 job tests, including both red tests, exact aligned route,
source-bound timestamp and malformed COMPLETE guards, cancellation, and
substride/full-window fractional-tail fail-closed controls. Synthetic decoder
transport only; not acoustic inference. Earlier neutral actual native Linux ARM64
long gate remains separate from this app-side correction.

A separate host JUnit class tests exact pinned neutral FLEURS Japanese 9s PCM
(CC BY 4.0; SHA 826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd)
and its simulated VAD views excluding the initial 1/159 samples, verifying
all *selected* real samples reach the decoder without changes. It uses synthetic
timing transport and does not claim acoustic performance. Supply fixture path
as `-Dstudio.qa.neutralPcm=/path/to/neutral-ja.f32`; source is the same prior
public fixture at 01dd5115cc319bd027660a73f8174894aa9998aa under
tools/classic-ct2-qa/neutral-ja.f32. No user media.

Android compile/full app-unit gate runs on the existing standard public
qa/balanced-app-job-entry workflow. No main, release, signer, paid runner,
or physical-device claim.

## Completed gates (exact source c8aa1c24ae9ee46c882ca977a2a64f95314e7128)

- The neutral host regression actually ran and passed JUnit **1/1** (three
  exact/selected PCM cases); fixture SHA verified before execution. The host
  Job suite passed **11/11** after the exact old-source red **2/11 failures**.
- Standard public Android [CI run 51573960050](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51573960050)
  completed **SUCCESS**, job 159399232635. Raw logs confirm actual
  `:app:compileDebugKotlin`, `:app:compileDebugUnitTestKotlin`,
  `:app:testDebugUnitTest`, `:app:assembleDebug`, and `:app:lintDebug`;
  Gradle BUILD SUCCESSFUL in 9m31s. ARM64 -O3 native verification,
  isolated 16 KiB translator JNI, WhisperSeg ARM64 16 KiB/no weights,
  and exactly one ARM64 Classic CT2 bridge/no CT2 or Silero weights
  all passed. This is compile/unit/package proof, not Android inference,
  physical Samsung runtime or a stable update. No artifact published.
- All six geometry source/test/evidence files fetched back and byte-matched
  prior to the doc-only update. No new full-weight fetch occurred.
