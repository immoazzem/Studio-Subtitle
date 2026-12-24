# Classic Faster original source timeline / stable-ts arithmetic

Isolated QA-only source after the verified raw and compacted batched word stages. This adds exact **model-free** source-time restoration, force ordering, non-speech probability-to-interval geometry and silence adjustment. The stage produces diagnostics, not SRT.

## Source and coverage

- Faster-Whisper `ed9a06cd89a93e47838f564998a6c09b655d7f43` restore_speech_timestamps and SpeechTimestampsMap (words use a single midpoint chunk, end boundaries use the previous chunk). This raw diagnostic matches observed upstream timing arithmetic, including potential out-of-source overhang; the process flags out-of-bounds values instead of silently clamping them.
- stable-ts `db1358dcc5f4ef7b252a64cdfa7f885e4d60d999` WordTiming millisecond rounding, Segment accessors, WhisperResult.force_order/check-sorted/remove_no_word_segments behavior, mask2timing and suppress_silence. Default later Stable-TS VAD mask uses 512 source samples each, ceil sample/window count (no extra terminal sentinel), strict p < .25 silence in default balanced sensitivity; min_word_dur=.1, nonspeech_error=.1, stable-ts ending punctuation includes 」. All are separate from the previously verified Faster decoder-input VAD.
- Wordless segments that the reference removes are still returned in diagnostic metadata; aggregate text coverage compares all raw lexical IDs with retained word IDs. Original source bounds/monotonicity flag is separate. The caller must also account for any deferred text in the earlier raw generation stage. No subtitle export or silent model fallback.
- 6 focused tests plus 128 deterministic exact source-executed differential cases passed locally (7 JUnit tests). The compressed fixture's decompressed SHA-256 is c084a835239d40f10ccaa9fc921cefca79af434b31396ebab48e554f41ac7fb7. Fixture generator extracts actual pinned result/stabilization/default/vad methods with exact SHA pins, using synthetic probabilities/word timings only; no Torch or speech checkpoint needed for that differential. Its comparison distinguishes the source-restored timeline, force order, omitted segments and final silence adjustments. It does not certify a detector or actual media pipeline. Android compile/unit/lint QA is separate (skipNative: previously verified native code is unchanged).
- Still needed: actual restored source timeline and actual stable-ts timing/regrouping validation, plus device integration and end-to-end speech coverage. No release, signing, main merge or user-facing preset.

## Stable-ts second VAD reproducibility gap and explicit candidate

The exact pinned stable-ts code loads `torch.hub.load(repo_or_dir="snakers4/silero-vad:master", model="silero_vad", onnx=False)` for the default wrapper. That branch moves. The WhisperJAV lock's packaged silero-vad 6.2.1 and the previously pinned Faster-Whisper Silero V6 batched ONNX are *not* proof of which Torch Hub checkpoint is used. Specifically the inner Faster ONNX shape/h,c and extra sentinel differ from this later source-waveform JIT probability loop.

Observed official master revision on 2026-12-24: [`446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4`](https://github.com/snakers4/silero-vad/tree/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4), commit date Nov 26. Its official hubconf selects the JIT by default, or the default opset-16 ONNX on explicit request; these are **separate candidate files** for comparison, not a silent substitute. Repository MIT license (Silero Team), [official license](https://github.com/snakers4/silero-vad/blob/446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4/LICENSE).

| Candidate | Exact bytes | SHA-256 |
|---|---:|---|
| `src/silero_vad/data/silero_vad.jit` | 2,241,404 | 07b3e9d41c520f59db3ca3f38fb944eb87e641bc3108ba14254f062b3fd9b24a |
| `src/silero_vad/data/silero_vad.onnx` | 2,204,103 | f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31 |

`compare_stable_silero.py` runs the exact pinned stable-ts probability loop and official JIT/ONNX wrappers (explicit observed revision, pinned CPU Torch & ONNX runtimes). It compares raw probabilities and silence masks at .35/.25/.1 using the previously licensed neutral and independent-distinct source audio, scaled source and synthetic numerical frame-edge fixtures. Exact observed mask equality is required; if it fails, it reports incompatibility, no threshold relaxation. A passing host result still needs a verified native Android ONNX inference path and does not establish universal equivalence or undo the dynamic upstream revision caveat. No ASR checkpoint download, no model files committed. Official VAD MIT source/license prior project notice remains applicable.
