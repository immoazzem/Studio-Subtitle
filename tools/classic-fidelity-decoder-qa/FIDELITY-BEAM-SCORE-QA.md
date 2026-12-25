# Fidelity Tiny: confirmed beam score-normalization mismatch

**The strict detector → Tiny → source-clock test is still red.** This green diagnostic confirms *why* it is red, not that the app transcribes the clip correctly. No app default, beam threshold or production code was changed.

[Full three-scene gate and layer isolation](https://github.com/immoazzem/Studio-Subtitle/blob/518f03e321e086599fe5b16e1a6ba6dd5c58e9ad/tools/classic-fidelity-decoder-qa/FIDELITY-MULTISCENE-QA.md) established that the 5-second input, actual scene selection, group selection and policy masks match, and that bypassing the frontend and using *upstream filtered logits* is still sufficient to reproduce the same beam divergence.

[Focused public Linux ARM64 run 51729085665, job 159913630671](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51729085665/job/159913630671), tested source `ca0a7f547bb144ae4d868965947a93dce2c9e146`. Reproduced from the measured original samples 1114464:1194464 of the previous licensed speech composite; input SHA-256 `8c7c7612fc966025e6526dbf2c4bcd7c3a51186ba2b2819a85a02cf398e53cf5`. The run uses the unchanged pinned 75,572,083-byte Tiny model, pinned PyTorch 2.11.0+cpu and pinned OpenAI source on a standard ARM runner; no multi-GB model or phone needed.

At step 15 every per-parent top-3 token ID still matched between the original and actual Kotlin ranker. **The per-parent log probabilities did not** (maximum difference over those steps 0.0001163483). Cumulative score differences then reversed the *cross-parent* second surviving beam:

| Candidate | Source cumulative log probability | Native cumulative log probability |
|---|---:|---:|
| parent 0, token 11195 | -7.8216357 | **-7.8222240** |
| parent 1, token 8276 | **-7.8215995** | -7.8222404 |

The source kept 8276 by about 0.0000362; native kept 11195 by about 0.0000164. Feeding canonical source FP32 normalized top-3 scores into an independent floating-point candidate accumulator reproduced all 34 source live states and the 33-token winner exactly. Using the actual native scoring method on the very same filtered logits reproduced the step-15 switch. This is evidence against altering token suppression, scene boundaries, timestamps or forcing a special-case transcript.

Next: match the pinned ARM PyTorch `log_softmax` reduction in the diagnostic native ranker (rather than more accurate but different double-precision normalization). Keep an independent held-out case and an ambiguity rejection if exactness cannot be shown. Pass the full three-scene gate on independently generated native logits; score-level success on copied reference numbers is not sufficient. If native encoder/decoder numerics still change the winning beam after correcting normalization, report that separately. Production large-v2, on-device inference, raw/final app export and signed S24 testing remain unverified.
