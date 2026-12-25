# Fidelity: a real multiscene source-clock test is blocked in Tiny beam search

**Status: red for the full transcription; no app preset or export enabled.** This extends [the one-scene, 2/8-group controls](FIDELITY-SELECTED-GROUPS-QA.md). Previous one-scene results remain green. All audio is licensed public neutral speech and digital silence; no new model/graphs, user media or checkpoints are bundled.

## Fixture and selection

The original 9-second [Google FLEURS Japanese fixture, CC BY 4.0](https://github.com/immoazzem/Studio-Subtitle/tree/01dd5115cc319bd027660a73f8174894aa9998aa/tools/classic-ct2-qa) is repeated four times, followed by 32 seconds of zero samples, then the same four repetitions. Mono Float32 as re-read from PCM16 at 16 kHz: 1,664,000 samples, SHA-256 `e1e6ee85a492082525369726b6c61fa58f22a2ed9c139d231128231d527dfe0b`. This is a reproducible QA composite, not a 104-second original conversation. Neither independent pipeline accepts expected cuts as input. WhisperJAV v1.10.4 source `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`; unmodified Fidelity Semantic settings: minimum 28 s, maximum 240 s, snap window 6 s, clustering threshold 22.

| Scene | Detected clock (s) | Published ASR slice (s) | Samples read [first, last) | Aggressive FireRed groups |
|---|---|---|---|---:|
| Speech | 0.000–36.160 | 0.000–36.510 | 0, 584160 | 8 |
| Silence | 36.160–67.904 | 36.064–67.968 | 577024, 1087488 | 0 |
| Speech | 67.904–104.000 | 67.554–104.050 | 1080864, 1664000 | 8 |

Actual Kotlin and the pinned Python detector agree, including the overlap padding and the clipped final PCM range. Native official FireRed differential passed all registered fixture/sensitivity comparisons (19,281 probability rows, 27 profile cases, max delta 3.58e-7). Those totals include the controls and direct probes. Upstream selected 16 groups and produced 16 raw segments, 326 words and 16 cues, with the first late-scene cue at 69.654 s and last cue ending at 103.964 s. These are the **upstream** outputs, not a matching native transcript or ground truth.

## First failing group, isolated

- [Original gate, `16a40c43`, 51725431911](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51725431911): [Android debug tests, lint and APK/ABI checks passed](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51725431911/job/159901829576); [ARM native end-to-end failed](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51725431911/job/159901830054). The two controls still pass. At scene index 2, group 0, raw segment 0: native/source local end 4.98/4.78 s, 29/26 words; token IDs differ. The exact full-track comparison deliberately stops here. No final native cue list is certified.
- [Layer substitution, `8dbeb838`, 51727092388](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51727092388): [Android passed](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51727092388/job/159907180478); [ARM comparison remains red](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51727092388/job/159907180241). The first failing group is 80,000 *identical* samples (5 s; original samples 1114464:1194464, SHA-256 `8c7c7612fc966025e6526dbf2c4bcd7c3a51186ba2b2819a85a02cf398e53cf5`).
- Replacing native MEL with upstream MEL, or bypassing the encoder with upstream audio features, does **not** repair the winner. In each case live beams first differ at step 15: native last IDs [3193, 11195] vs source [3193, 8276]. Winners have 37 vs 33 IDs, first differing at zero-based index 18.
- Even feeding the **original cached PyTorch decoder's already filtered logits** to the native beam reproduces the same first divergence at step 15. The independent raw-logit replay also reproduces it; there are zero policy-mask differences up to divergence. This specifically localizes a sufficient mismatch to native beam score/ranking logic; it does not prove encoder/graph numerics universally identical. Next: compare per-row normalized top-3 scores and accumulated candidate ranking at that step. Do not mask the comparison, force timestamps, or retune cut/silence thresholds.
- Other coverage: local detector-only preflight of a different 91.380 s, two-utterance composite (FLEURS validation row 2 five times, 3 s silence, row 3 four times; re-decoded SHA-256 `cd0637c79039681ca69928b73de5937bf9cccb28b571fb58987daeef64969692`) produced the same natural cut at 42.944 s in Python/Kotlin. No FireRed/Tiny inference or transcript claim for this second candidate.

This is standard public CI/Linux ARM64 host Tiny diagnostics, not large-v2, parity of shipped presets, an on-device benchmark or a signed S24 Ultra upgrade. Raw track and final export gates remain unchanged.
