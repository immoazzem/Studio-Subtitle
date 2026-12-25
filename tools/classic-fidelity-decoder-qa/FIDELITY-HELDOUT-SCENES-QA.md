# Classic Fidelity: two real scenes on eight held-out Japanese recordings

The debug-only native pipeline and the pinned upstream reference independently transcribed the same 94.5 seconds on Linux ARM64. They selected the same two scenes, retained the same 19 cues on the original file clock, and rejected the same three raw segments for low log probability. This is parity **on this input, on multilingual Whisper Tiny**; it is not a speech-accuracy score or a shipped Android preset.

**Evidence:** [tested source `0b315251b891d3265cb56f3f77fb14ee53a9766c`](https://github.com/immoazzem/Studio-Subtitle/commit/0b315251b891d3265cb56f3f77fb14ee53a9766c) · [run 51740527974](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51740527974) · [Linux ARM64 differential, job 159950135273](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51740527974/job/159950135273) · [Android Gradle + APK checks, job 159950135677](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51740527974/job/159950135677).

## Input, without repeated utterances or added silence

[Google FLEURS](https://huggingface.co/datasets/google/fleurs), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/), Japanese validation data at revision `70bb2e84b976b7e960aa89f1c648e09c59f894dd`. [Fixture manifest and preparation](prepare_heldout.py) pin each complete recording, sentence ID, sample count and WAV SHA-256. Credits remain with the FLEURS contributors. Each of rows 13, 14, 15, 17, 34, 53, 59 and 81 appears once; none appeared in the earlier four-utterance fixture. No sample was looped, trimmed, level-adjusted or generated. No gap was inserted. This is an **assembled recording of read sentences, not an uninterrupted conversation**. The dataset represents both male and female speakers here; it does not establish eight unique speakers.

Concatenated 16 kHz mono Float32: 1,512,000 samples, SHA-256 `7496292c34b533ec81d113dc6f257ac7a498bcb74677ac1027fc3a39ece7c9a2`. Re-read from the upstream PCM16 WAV: SHA-256 `c20e39a25808d0deac1e0c898077966c09d376d182080040099e570ee53838f4`. Both recognizers start from the latter samples. No dataset transcription, speaker label, expected cut or output is passed as input. Audio, graph files and transcript text are neither uploaded nor bundled.

The change in source speaker category happens at 53.460 s. The independent Semantic detectors cut at **53.664 s**, not at the concatenation point. Unchanged WhisperJAV v1.10.4 Fidelity settings: 28 s minimum, 240 s maximum, 6 s snap window, distance 22. The earlier 91.38 s preflight looped recordings and was **not** used as held-out evidence.

| Detected interval (s) | Actual ASR interval (s) | Read samples [first,last) | Aggressive FireRed groups | Kept cues |
| --- | --- | --- | ---: | ---: |
| 0–53.664 | 0–54.014 | 0…864224 | 11 | 11 |
| 53.664–94.500 | 53.504–94.550 (read to EOF) | 856064…1512000 | 8 | 8 |

## What the independent comparison proves

- Pinned WhisperJAV Semantic + official FireRed/PyTorch selected groups independently of the Kotlin planner and native Kaldi/ORT detector. The actual native detector also passed the Conservative/Balanced/Aggressive profile checks on this recording, including the exact group PCM spans. **ASR is tested only for Aggressive.**
- Pinned OpenAI Tiny plus upstream WhisperPro filtering and SRT stitching agreed with the native Kotlin/ORT path on 19 windows, 22 raw segments, **403 committed IDs, 314 aligned words**, and **19 original-clock cues**. Word/segment text and boundaries and all stitched millisecond times matched exactly. The three low-logprob rejections matched; no nonverbal rejections. Maximum score delta 3.15e-6; maximum word-confidence delta 1.37e-5 (unchanged 1e-4 thresholds).
- Last cue before the cut: 46.780–51.340 s. First cue after it: 54.324–57.964 s. Last retained cue: 87.654–89.814 s. The recording continues to 94.500 s: matching the reference does **not** prove that everything audibly said was transcribed.
- Previous 9 s, 66 s and 104 s controls still pass unchanged. Android unit tests, lint, debug assembly and 16 KiB ARM64 packaging checks passed. No Android inference was executed by these jobs; no exported subtitle, production APK or signer change.

## Next integration check

Exercise this same path from the **Android debug project job** with the verified Tiny/FireRed model files supplied separately. Rerun with the same neutral input on an ARM64 Android runtime; check on-device raw-cue containment, original clock, cancellation and preservation of existing project tracks. Keep output diagnostic-only and raw Japanese separate. A production large-v2 model check and same-signer S24 upgrade are separate gates. Do not enable the Fidelity preset or final subtitle writer on this evidence alone.
