# Classic Fast — bounded Semantic scene input QA

Isolated QA child of `0af503cfc3a6acc9ed0e890df37c3c29df08419f`.
No main merge, normal preset, signed APK, subtitle publication, or ASR-weight transfer.

## Pinned runtime decision (WhisperJAV v1.10.4)

Exact upstream commit [18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c):

- [FastPipeline](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/pipelines/fast_pipeline.py) uses StableTSASR with `turbo_mode=True`, **once per extracted scene**, and then the scene SRT stitcher with each scene's extracted start offset. Faster calls the same batched CT2 path once on the full recording, not a scene loop.
- [CLI and legacy resolver](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/config/legacy.py) override the declared historical Auditok component with default **Semantic** scene detection; the [CLI](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/main.py) default sensitivity is **aggressive**, not the Stable-TS options' balanced field defaults. Fast has no pipeline-specific semantic scene override.
- Default Stable-TS checkpoint is multilingual `large-v2`, same exact pinned CT2 model family used and independently verified for the prior Faster QA, not an arbitrary GGUF/turbo substitution. [Stable-TS component](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/config/components/asr/stable_ts.py) and [ASR wrapper](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/stable_ts_asr.py) set batch size 8; inner faster-whisper VAD is always distinct from the later stable-ts silence threshold.

| Fast sensitivity | Semantic min/max (s) | beam / patience / best-of | stable-ts silence threshold | raw profile dispatch |
|---|---:|---:|---:|---|
| Conservative | 30 / 420 | 1 / 1.5 / 1 | .35 | blocked |
| Balanced (explicit) | 20 / 420 | 2 / 2 / 1 | .25 | existing verified-compatible raw options only |
| Aggressive (CLI default) | 10 / 180 | 5 / 2.5 / 3 | .10 | blocked |

All profiles: 6 s snap, threshold 22, batch 8, Japanese transcribe, word timestamps, regroup, stable-ts VAD true and temperature [0]. Other component fields (compression/logprob margins/no-speech/previous-text/suppression) are checked in the exact oracle fixture. The explicit **balanced sensitivity** is not the Classic Balanced pipeline: the latter uses FasterWhisperPro sequential/VAD-enhanced, default semantic 28/240, while Fidelity uses WhisperPro/OpenAI Whisper, default FireRedVAD segmenter and 28/240 semantic bounds. CT2 here is NOT a faithful Fidelity engine.

## Implemented diagnostic

- Debug-only audio/video project card: **Classic Fast · input check**, with actual conservative/balanced/aggressive selector (default aggressive). Existing cached or newly normalized project WAV, fingerprint checked before demux, 2-minute safety cap. Uses the exact existing 1.25 MB Silero detector only, never downloads an ASR checkpoint, never modifies any subtitles. Existing Balanced and Faster route bodies/UI remain unchanged.
- `StudioClassicFastPlan` reuses the actual native JVM Semantic feature/Ward/silence/scene module with the Fast-specific bounds. Upstream vendored `Segment.to_dict()` rounds padded ASR start/end to millisecond precision **before** adapter sample truncation; retain those exact offsets, scene overlap, and un-clamped declared end. Clamp physical PCM extraction only. Preserve separate original and compacted scene offsets. Reject invalid/empty geometry, over-bound source, out-of-order/incomplete VAD, cancellation.
- One immutable bounded source snapshot; each scene independently executes the existing verified tiny Silero ONNX detector + inner Faster packing, including empty scenes (no decoder input), and resets compressed offsets to zero per scene. No scene merging into Faster or fixed window fallback.
- Internal `decodeRawQa`, not invoked by the card, uses the actual same-cache FST1 raw CT2 bridge independently per nonempty scene only for explicit balanced **sensitivity**; existing full manifest read-lease verification remains mandatory, no model download or other sensitivity fallback. Missing/invalid model fails before dispatch. Native model currently reloads per scene; performance parity not asserted. Scene-local raw rows retain exact extraction offset; no subtitle export. No Fast-specific actual acoustic model inference executed in this checkpoint.

## Independent checks

`generate_fast_oracle.py` executes exact source AST config presets, actual vendored timestamp serialization and actual semantic adapter slicing; then pinned faster-whisper VAD and packing on synthetic probability streams. Source blobs checked, three profiles and 24 multi-scene fixture cases, sample and packed Float32 CRCs. Fixture SHA-256 `10e70082b46c634598eb7bf93d1d4c156497e281bcc080d10625912f14cfc918`. Initial red (absent route): 5/5 failed. Final local JVM: **6 passed**, including actual model-cache pre-dispatch rejection, invalid/incomplete geometry, cancellation, independent scene dispatch, and real existing Semantic core on silence.

`real_fast_reference.py` and `FastRealQaCli.kt`: actual pinned vendor v7.2.0 Semantic engine + actual desktop adapter and exact pinned first Silero ONNX compared against actual Kotlin native Semantic + Java ONNX on the same licensed neutral Google Research FLEURS Japanese 9s recording (CC BY 4.0; existing attributed fixture commit `01dd5115cc319bd027660a73f8174894aa9998aa`, SHA `826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd`); extra inputs repeat this speech and insert silence only. Observed host libraries numpy 2.3.5, scipy 1.17.0, sklearn 1.8.0, librosa 0.11.0, soundfile 0.13.1, numba 0.68.1, ORT 1.32.0. Local actual comparisons all exact:

| Input | Source samples | Scene count | Packed windows |
|---|---:|---:|---:|
| 9 s, explicit balanced | 144000 | 1 | 1 |
| 33 s repeated, aggressive | 528000 | 1 | 1 |
| 69 s repeated, conservative / crosses 60 s analysis block | 1104000 | 1 | 2 |
| 66 s with 30 s inserted silence, aggressive | 1056000 | 3 | 2 |

The genuine 3-scene run preserves exact overlapping ranges and **silence middle scene with zero windows**, then independent source-local offsets:

```
0|0.0|18.974|0|303584|0:255488:0779f838
1|18.274|47.968|292384|767488|-
2|47.554|66.05|760864|1056000|0:248800:229d9b8c
```

Source-only local JVM compilation (not an older QA jar) also passed the 3-scene comparison. `run_real_fast_qa.sh` reproduces exact profile/fixture and all actual host inputs with verified public source/model/fixture bytes. Both hosted standard free jobs passed on exact source `f76fa42c6c5761eb43eae4dee2f646b2af38dcac`: [run 51618303396](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51618303396). [Source-only independent host 159547505316](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51618303396/job/159547505316) regenerated the fixture byte-for-byte and all four actual desktop/native ONNX checks, including the three-scene silence case. [Android 159547504879](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51618303396/job/159547504879) ran full `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` (BUILD SUCCESSFUL 9m40s), passed exact ARM64 JNI/16 KiB ABI allowlist, translator/WhisperSeg/native APK verification, and exactly one ARM64 Classic CT2 bridge/no ASR or Silero weights. No APK artifact released. No handset or full model inference data.

## Still gated

Aggressive and conservative raw decode profile parameterization/actual inference (no balanced substitution), full Fast independent scene-local original-time Stable-ts silence/regroup and scene SRT stitching/serialization, existing upstream Japanese merge defects phases 2.5/6, alternative scene detectors, actual S24 Ultra job execution and update signing. No normal Fast preset or export until these gates are demonstrated.
