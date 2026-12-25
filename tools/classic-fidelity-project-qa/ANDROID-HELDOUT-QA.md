# Classic Fidelity Tiny: held-out speech through the Android project action

On an **Android API 35 x86_64 emulator**, the debug project action and a separately regenerated **Linux ARM64 upstream reference** produced the same ordered token sequences, words, and source-clock cues on the 94.5-second fixture. This is a bounded parity result, not a CER score or a production release.

**Tested candidate:** [`25479c70f0283b7861ad6352ce3937daa85202b5`](https://github.com/immoazzem/Studio-Subtitle/commit/25479c70f0283b7861ad6352ce3937daa85202b5), branch `qa/classic-fidelity-android-heldout`.

| Independent check | Evidence |
| --- | --- |
| Android UI, real inference, prior-result preservation | [Run 51755919662, emulator job 159999530668](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51755919662/job/159999530668) |
| Fresh upstream Semantic / FireRed / OpenAI Whisper Tiny / WhisperPro reference from the [unchanged prior held-out proof](https://github.com/immoazzem/Studio-Subtitle/tree/1d411014c9821004fcbfe431abe7ecfe1f459b22) | [Same run, Linux ARM64 job 159999531053](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51755919662/job/159999531053) |
| Ordered cross-runner comparison, after Android had independently finished | [Same run, differential job 160002768549](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51755919662/job/160002768549) |
| Android unit tests, lint, normal debug assembly and ARM64 native packaging checks on the same candidate (no ARM64 Android inference) | [Run 51755919613, job 159999530417](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51755919613/job/159999530417) |

## Input and result

The input is the [previously pinned held-out fixture](../classic-fidelity-decoder-qa/FIDELITY-HELDOUT-SCENES-QA.md): eight distinct neutral Japanese FLEURS validation recordings joined once, with no repeated audio or inserted gap. Credit: [Google FLEURS contributors](https://huggingface.co/datasets/google/fleurs), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/). This is 1,512,000 samples of read sentences from two published speaker categories, not an uninterrupted conversation or proof of eight unique speakers.

A saved project's **Run Fidelity Tiny diagnostic** action read the checked PCM16 WAV. Six pinned model assets were supplied separately; no gold tokens, cuts, words, or cues were present in the app. Its own Semantic / Aggressive FireRed / Tiny pipeline produced the private diagnostic. Only the comparison step consumed both sides' evidence. The cross-runner evidence contains ordered fingerprints and numeric confidence values, not a transcript. No audio, graph, subtitle or APK artifact was uploaded by this differential.

- **2 scenes, 19 groups, 22 raw segments.** Scene ASR boundaries and sample spans, group boundaries, segment identities, seek positions, text and group-local segment times all matched. The second padded scene starts at 53.504 s.
- **403 committed token IDs** matched in order within their original segments, not just in count. **314 words** matched on their text, exact group-local times and unrounded times derived from their group and scene origins. The **19 cues** matched in order on both text and original-file millisecond boundaries. The first retained cue after the cut begins at 54.324 s; the last ends at 89.814 s. Three low-log-probability segments were rejected, and zero by the nonverbal filter.
- Maximum absolute difference in segment average log probability: **2.0435878 × 10⁻⁶**. Maximum word-confidence difference: **1.3172626 × 10⁻⁵**. The existing **10⁻⁴** rule was not relaxed; no timing, token or text tolerance was used. [Comparison code](heldout_evidence.py) and [sensitivity tests](test_heldout_evidence.py) cover equal-count token swaps, changed text and submillisecond word shifts.
- The [previous Android diagnostic](ANDROID-PROJECT-QA.md) did not persist individual word boundaries. On the real 9-second positive control, the previous writer failed the new word-evidence check for that reason. The candidate passed it. The app still loaded the verified Tiny graphs from streamed private files; large-heap mode was not used. The process reported **201,326,592 bytes (192 MiB)** of Java heap limit. That figure is not a measurement of total or native peak RAM.
- Cancelling a second run of the held-out project left its completed diagnostic byte-identical. Saved project metadata, edited Japanese, raw Japanese and English tracks remained unchanged. Missing/corrupt-asset controls passed on the prior writer in the same workflow; asset preflight was unchanged. No subtitle was exported; the regular Fidelity preset remains gated.

**Next:** repeat the same project action and exact comparison on an **ARM64 Android runtime**, then check full-size model behavior and an owner-signed update separately. Neither a Linux ARM64 oracle nor an ARM64 APK packaging check is Android ARM64 inference. This run does not establish other model/profile parity, Galaxy S24 Ultra performance or install-over compatibility.
