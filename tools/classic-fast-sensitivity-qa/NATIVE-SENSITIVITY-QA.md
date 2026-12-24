# Classic Fast/Faster native sensitivity profiles — raw transport QA

Child of verified Fast input proof `d24b2f720d86b3a791d32bbc4867aa1c997d4d74`.
No new JNI, app raw dispatch, normal preset, main merge, release or APK.
The existing debug Fast input selector remains input-only and old Faster
raw JNI still invokes its explicit balanced-sensitivity constructor. No
new profile can be silently selected through an existing call.

## Exact effective settings

`derive_sensitivity.py` independently executes actual pinned WhisperJAV
v1.10.4 StableTS component, `legacy.py` structured parameter mapping,
actual StableTSASR filter/preparation, pinned stable-ts fork's
`faster_transcribe` and `_inner_transcribe` routing (only the ASR call
captured), and actual Faster-Whisper `BatchedInferencePipeline.transcribe`
configuration expression. Source SHA/Git blob pins and exact existing
large-v2 tokenizer SHA are mandatory. All three observed effective
settings (local independent source, no ASR weights):

| Sensitivity | beam | patience | suppress blank | suppression IDs | previous text requested/effective |
|---|---:|---:|---|---:|---|
| Conservative | 1 | 1.5 | true | 88 | false / false |
| Balanced (existing) | 2 | 2.0 | true | 88 | false / false |
| Aggressive (CLI default) | 5 | 2.5 | false | 0 | true / false |

Critical pitfalls: aggressive `suppress_tokens=[]` stays empty because
upstream calls `get_suppressed_tokens` only for truthy arguments.
Do not supply the six special tokens or the balanced non-speech list.
Batched configuration always forces previous-text conditioning false,
even when requested true. Independent copies of Japanese prompt IDs
50258/50266/50359 remain per window. Upstream batch forwards beam,
patience, length/repetition, suppression and one temperature 0.0; it
does NOT forward its unused Python initial timestamp of 0.0. Retain native
CT2 default index 50. No temperature or previous-text retry, no silent
precision fallback, and no logprob/no-speech threshold-based raw dropping.

Existing C++ `faster_options()` is unchanged behavior; explicit new
constructor validates the profile before model construction. Conservative
changes only beam/patience, aggressive also clears suppression and
disables suppress_blank. Existing balanced constructor delegates to its
exact old options. The same independent CT2 batch, same encoded activation
for DTW and raw FST1 serializer are used. No JNI symbol or app routing
changes in this stage.

Local test-first negative control intentionally mapped all sensitivities
to balanced: four expected failures (conservative/ aggressive beam,
aggressive suppression, unknown sensitivity before model load). All new
C++ checks and existing Faster batch/alignment transport suite green after
fix. This is a transport double, never acoustic proof.

## Actual cache-only verification

`FasterSensitivityCli.cpp` uses actual native CTranslate2 4.8.3
int8_float32, explicit sensitivity and FST1 packet validation.
`compare_actual_sensitivity.py` first runs every native model call sequentially
and closes it, then loads the independent pinned Python actual engine once
and executes the pinned `generate_segment_batched` and `forward` /
timestamp split / same-activation DTW using actual derived options.
Compares geometry, generated IDs, raw/average/no-speech metadata, committed
and deferred IDs, segment timing, DTW path/token probabilities; strict
mismatch fails closed. No frozen feature substitution.

Cases: earlier verified neutral repeated two-window and four-speaker
distinct CC-BY 4.0 FLEURS inputs (conservative/aggressive, plus repeated
balanced regression); actual previously verified 66s three-scene Fast
Semantic stress geometry, middle silence receives no ASR call, two
separate aggressive speech-scene invocations offset zero. Reuses exact
existing model cache via separate ordinary public ARM64 cache scope;
requires cache hit and every model file SHA, never fetches model.bin.
No protected media or user audio. No actual source-time Fast silence/
regroup/Japanese cleanup or SRT claims. ## Executed proof

Exact source `ed502a65cce06353144caaea7edb7c4e085b7feb` [Android run 51621644507/job 159558698309](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51621644507/job/159558698309): 24 new, 27 existing batch and 17 alignment transport checks, native Android ARM64 compile, full unit tests/lint/debug assembly (BUILD SUCCESSFUL 11m58s), exact existing JNI allowlist and 16 KiB alignment, one ARM64 bridge/no CT2 or Silero weights. No APK published.

[Actual cache-only ARM64 run 51621766546/job 159559116962](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51621766546/job/159559116962), cache branch commit `83f4c618a3d2d335eac1b26aa420f211f60179fd`, verified exact source checkout and exact cache restore/full SHA manifest (3,086,912,962-byte model.bin; no download fallback). All seven actual model batches, strict native-vs-pinned-Python generation, token IDs, score/no-speech, segment/deferred IDs, DTW paths and probabilities:

| Actual input / profile | Windows | Exact raw IDs | Exact DTW pairs | FST1 bytes |
|---|---:|---:|---:|---:|
| Faster repeated balanced regression | 2 | 214 | 2649 | 24776 |
| Faster repeated conservative | 2 | 163 | 2600 | 23564 |
| Faster repeated aggressive | 2 | 265 | 2698 | 25988 |
| Faster distinct conservative | 1 | 146 | 1537 | 14716 |
| Faster distinct aggressive | 1 | 146 | 1537 | 14716 |
| Fast Semantic scene #0 aggressive | 1 | 48 | 846 | 7620 |
| Fast Semantic scene #2 aggressive | 1 | 48 | 846 | 7620 |

Totals **7 independent batches, 10 windows, 1,030 generated IDs, 12,713 DTW pairs exact**. Actual Fast middle silence scene had zero windows, no ASR call. No feature freezing, no alternate profile or precision; wall 10m57.81s / maximum RSS 3,982,168 KiB (full sequential cache-only host process, not S24 latency/RSS). Actual raw FST1 generation/alignment on this selected input is proven. Still no new JNI/profile dispatch enabled, no physical Android inference, scene-local complete timing/stitching, Japanese cleanup or subtitle publication.
