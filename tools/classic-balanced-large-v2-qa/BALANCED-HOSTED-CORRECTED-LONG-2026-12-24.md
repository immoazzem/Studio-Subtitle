# Hosted corrected actual long native test — 24 December 2026

Run [51569136643](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51569136643), exact code/workflow commit af7f5c9de961b2077311a7f0d0a06368e612ec10, completed PASS. Standard GitHub public Linux x64 runner, no larger paid runner, APK, release, or artifacts uploaded. Host-only evidence, not Android or S24 Ultra timing.

## Durable model cache

Runner reported 15,816,654,848 memory bytes available and 91,064,590,336 disk bytes. The exact pinned public model bundle verified in full (model.bin 3,086,912,962 bytes, SHA256 bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a, all 3 sidecars). Transfer completed in one bounded download. Current cache usage confirmed 6,270,812,221 bytes before cache save. Successfully saved the complete checksum-verified model BEFORE inference under key studio-balanced-public-model-f0fe8156-bf2a9746382e1aa7 within default 10 GB. Cache is subject to GitHub eviction; validate hashes on every restore. No customer data or credentials in the cache.

## Corrected actual native inference

Pinned CT2 4.8.3 wheel and C++ headers, corrected five JNI TUs, exact eleven exports, compiled Kotlin 2.0.21. Actual neutral FLEURS 9s CC BY 4.0 input repeated at 0, 10, 20 and 32s, original 41s / supplied compact 39s. One model session. Actual windows:
- 3000 frames, 53 committed IDs, measured seek 914
- 2986 frames, 41 committed IDs, measured seek 1868
- 2032 frames, 43 committed IDs, terminal seek 3900/3900

Actual result COMPLETE, 3 windows, 137 committed tokens, 3900/3900 consumed frames, 5 cues, no pending tokens. Bounds (ms): 1680–5280, 5280–9140, 11680–18680, 21640–27120, 27120–29040. Independent pinned Faster-Whisper split, seek, DTW word grouping, smoothing, original-timeline restoration produced byte-identical SRT (SHA256 a5b8326e33fa2f8563f9636a6b423d8a1184a0beceed11af2e2b6975d8642c00). Process wall 40.49 s, peak RSS 3,898,312 KiB (~3.72 GiB), exit 0.

The actual generated path differs from the earlier Linux host failure; this run is not a replay of exactly the same third-window raw 40 ms overhang, which is separately covered by the recorded exact packet and terminal-overhang regressions. Full consumed frames and independent identical processing output establish timing pipeline consistency, **not independent acoustic accuracy or complete spoken-dialogue recovery**; the final cue ends 29.04s despite the 41s original repeated-speech input. Assess acoustic/word coverage and realistic input on-device rather than claim production-quality transcription from this stress fixture. The measured memory peak is host-only; re-evaluate conservative Android headroom before a phone trial.

## Next

Observe independent Android branch build and test run 51568561194. Preserve exact signer update gate, evaluate device free-lab route, actual native ARM64 model inference, complete spoken-dialogue coverage and original export. No new stable APK or main merge.
