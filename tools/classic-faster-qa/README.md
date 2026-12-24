# Classic Faster: Android input-plan QA

**What is available:** on this QA branch, in a debuggable build, open an audio or video project in Studio and choose **Classic Faster · input check → Check Faster audio → Check audio**. It reuses or prepares the project's normalized audio, verifies the small Silero V6 detector, and reports retained speech, decoder windows and batch count. Existing Japanese/English subtitles are not modified. This does **not** run transcription, download a Whisper checkpoint, enable a desktop preset in release builds, or dispatch to the Balanced/Tiny/GGML engines.

## What the desktop actually does

- [WhisperJAV v1.10.4 Faster pipeline](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798/whisperjav/pipelines/faster_pipeline.py) calls StableTSASR with `turbo_mode=True` **once on the whole recording**. Fast is a different, scene-based pipeline. Here “turbo mode” denotes the CT2 backend, not a request for large-v3-turbo weights; the [default Stable-TS component model](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798/whisperjav/config/components/asr/stable_ts.py) is large-v2.
- [StableTSASR](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798/whisperjav/modules/stable_ts_asr.py) sets batch size 8. The [pinned stable-ts wrapper](https://github.com/meizhong986/stable-ts-fix-setup/blob/db1358dcc5f4ef7b252a64cdfa7f885e4d60d999/stable_whisper/whisper_word_level/faster_whisper.py) dispatches that request to the batched faster-whisper pipeline, **not** the sequential loop used in Balanced QA.
- The [batched decoder](https://github.com/SYSTRAN/faster-whisper/blob/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper/transcribe.py) uses inner Silero VAD (threshold 0.5, max speech 30s, min silence 160 ms, 400 ms padding) and the pinned [collect_chunks](https://github.com/SYSTRAN/faster-whisper/blob/ed9a06cd89a93e47838f564998a6c09b655d7f43/faster_whisper/vad.py) packing rule. This is **separate from** the stable-ts post-decode silence adjustment and sensitivity thresholds.
- Decoder inputs contain speech spans in source order; exactly 30 s fits, overflow starts another window; offsets count retained samples only. Empty VAD produces no input features. A window with invalid or oversized spans is rejected instead of silently trimming. If inference is later wired, restored subtitle times must refer to the **original** recording, not compressed offsets.

## Checks and limits

The UI uses the existing Android ONNX Runtime detector and the same verified 1,249,744-byte Silero file/cache as earlier Classic trials. `StudioClassicFasterPlan` accepts probabilities from the complete scan only. Incomplete, cancelled and out-of-order scans cannot publish a plan. Android's existing ORT bound is 120 seconds; reject longer files before preparing the detector. This bound is not a desktop limitation.

`StudioClassicFasterPlanTest` includes a 53-case pinned Python reference fixture, PCM sample ordering and exact-fit/overflow boundaries, eight-window batching, silence, invalid spans, incomplete streams and cancellation. The reference drives the actual pinned VAD and packing functions with synthetic probabilities; compares offsets, lengths and CRC32 of **all** packed little-endian Float32 samples. This isolates VAD post-processing/packing; it is not a physical-device or model quality test. To regenerate:

```sh
python tools/classic-faster-qa/generate_oracle.py /path/to/pinned/faster_whisper/vad.py app/src/test/resources/classic-faster-input-plan.tsv
```

**Still gated:** native batched decode with the effective Stable-TS profile, stable-ts silence adjustment and Japanese regrouping, end-to-end reference subtitles, and physical-device validation. The normalized input flow and CT2 large-v2 weight family are shareable with Balanced; its sequential decoder, timing and preset flags are not substitutes. No signed release or main-branch change.
