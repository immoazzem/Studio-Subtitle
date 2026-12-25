# Classic Fidelity: detector-selected group evidence

This is a **diagnostic**, not an enabled Fidelity preset or a signed release. It closes the artificial-cut limitation of the previous [group timeline](FIDELITY-GROUP-TIMELINE-QA.md) check on bounded neutral speech. There is no model download path in the app and nothing is exported. The real WhisperJAV Fidelity recognition checkpoint is multilingual **large-v2**; this experiment uses the named multilingual **Tiny** checkpoint to bound runner cost. It does not establish recognition quality or equivalence for a different model.

## Two independent paths

- **Reference:** use the hash-pinned WhisperJAV v1.10.4 Semantic adapter, upstream FireRed postprocessing and official PyTorch FireRed VAD to decide the speech groups. Run the pinned OpenAI Tiny model once per selected contiguous group using the Aggressive CPU policy. Use the upstream methods for filtering, local SRT and stitching, not a handwritten clock oracle.
- **Candidate:** start again from original PCM. The native Kotlin Semantic planner, Kaldi JNI Fbank, CMVN and official FireRed ONNX graph independently choose the groups. Run each materialized group through OpenAI log-MEL JNI, the real Tiny Java/ORT model, beam search and word alignment. Keep raw words on their group clock; only the filtered presentation receives group and scene offsets.
- Compare scene boundaries, group offsets/sample ranges and CRC of the exact source bytes, raw committed token IDs and words, adjusted local rows, and stitched cue text and integer millisecond times. Raw word probabilities and segment scores must agree within 0.0001. Unknown CPU lanes, unverified beam finalization, bad seek advancement or an unavailable group fail the diagnostic rather than producing a partial track. A successfully decoded group without speech remains a valid empty result.
- Audio is the repo's existing credited neutral Japanese recording and its derived four-repeat/long-silence case. The upstream detector keeps the long recording in one Semantic scene and splits it into eight FireRed groups, with late cues after the deliberate silence. No scene boundary was imposed to make the test pass; actual multi-scene inference remains unproven. The two existing small-model environments remain separate because their pinned reference dependencies differ. Generated graphs, recordings, raw words and expected outputs stay temporary on the runner.

## Reproduce

The public QA workflow on this branch runs the existing Android debug Gradle tests/lint/APK/ABI checks and a separate native ARM64 Linux job. On a standard ARM64 Linux runner, the workflow executes both existing reference harnesses, followed by `selected_groups_reference.py` and `FidelitySelectedGroupsCli`. It uses the already verified 75,572,083-byte Tiny and 2,368,049-byte FireRed checkpoints. No large-v2 checkpoint, real account data, keystore, automatic release or physical device is involved.

## Evidence

Tested source: [17020cea54041129c7feafb27c47be3a24b861d5](https://github.com/immoazzem/Studio-Subtitle/commit/17020cea54041129c7feafb27c47be3a24b861d5). [Free public Actions run 51719075656](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51719075656), [native Linux ARM64 job 159881101212](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51719075656/job/159881101212), [Android checks 159881101462](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51719075656/job/159881101462).

| Case | Semantic scenes | Real groups / decode windows | Committed IDs | Raw words | Original-time SRT cues | Last cue end |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Neutral 9 s | 1 | 2 / 2 | 54 | 44 | 2 | 8,980 ms |
| Neutral 66 s with 30 s silence | 1 | 8 / 8 | 207 | 168 | 8 | 65,980 ms |

All ten groups' source samples (CRC and bounds), segment text and IDs, raw word text/start/end, filtered rows, and stitched cue text/start/end matched the independent source. Max avg-logprob difference 0.0000386920; max word-probability difference 0.0000169278. Neither real case dropped a segment at the logprob/nonverbal filter. Raw predictions are not recognition ground truth.

- **Red → green, completeness:** a missing second group was initially treated like valid silence (1 of 31 local Kotlin checks failed). The bridge now fails the whole diagnostic for an unavailable group; all 31 passed. A genuine empty decoded group stays valid.
- **Reference rejected a mistaken fixture assumption:** [first ARM run](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51717976520/job/159877513819) showed the original Semantic detector kept the long neutral recording as one scene. No boundaries were planted and no thresholds were changed. The corrected check requires the exact 2/8 real FireRed groups and at least one long-case cue beyond 45 seconds.
- The results are from Tiny on a native Linux ARM64 runner, **not** production large-v2 inference or inference on a Galaxy S24 Ultra. Genuine multi-scene inference with nonzero Semantic-scene offsets, other speakers/acoustics and rejected real groups remain separate coverage. Next: select a naturally multi-scene licensed neutral fixture with diverse speech under the existing 120 s budget, verify upstream selection first, then run the same unchanged comparison. No model, release signing or APK update is offered here.

The Android job passed `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, package and ELF checks. It verified all ten debug QA classes and 16 KiB ARM64 load alignment, with no ASR weights/graphs bundled. This was not an emulator or handset inference test.
