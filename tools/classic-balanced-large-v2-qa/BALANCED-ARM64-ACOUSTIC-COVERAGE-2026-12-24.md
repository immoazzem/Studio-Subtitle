# Independent speech-coverage check on Linux ARM64 (2026-12-24)

**Outcome:** the real native Balanced decoder produced timed text for each of four *different* Japanese source utterances, including the final one beyond 30s. A deliberately repeated utterance is still omitted with the pinned Balanced profile. Frame consumption and timing parity alone do not certify speech coverage. No app-default change or release.

[Standard public Actions run 51577389876](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51577389876), [job 159410679364](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51577389876/job/159410679364), [tested commit 0666e1b1](https://github.com/immoazzem/Studio-Subtitle/commit/0666e1b1f954fb1e38df28f4580ee37515d9cc8c). Job succeeded; pinned 4-file large-v2 cache hit required and independently checksum-verified; no model transfer from upstream, new model cache, device reservation or signing. Actual native AArch64 JNI and CT2 4.8.3 CPU INT8_FLOAT32, 4 threads. [Fixture license, attributed source, acquisition pins, and predeclared thresholds](ACOUSTIC-COVERAGE-PROTOCOL.md).

## Four different utterances: independent labels and native timing

43.05s complete source / 4305 frames, 3 native windows, 139 committed text tokens, 6 exported cues. All 4 timed source-utterance gates passed. The distinct combined PCM SHA256 was `8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329`. The SRT SHA256 was `acb6954e2c8917621a78f5a4f50029b2d60ea7f419ba3b52099cf7adc183038e`, identical to the separate pinned Faster-Whisper processing oracle on the same native captures. The transcript-scoring pass is independent of that replay: it used four original Google FLEURS Japanese ground-truth texts not seen by inference.

| Validation row (utterance ID) | Original source slot (s) | Greatest-overlap native cues | Matched anchors | Character edits / reference |
| --- | ---: | ---: | ---: | ---: |
| 2 (1607) | 0–7.98 | 1 | 3/3 | 1/28 |
| 3 (1634) | 8.73–20.85 | 2 | 3/3 | 3/43 |
| 9 (1628) | 21.60–32.70 | 1 | 3/4 | 10/43 |
| 11 (1596) | 33.45–43.05 | 2 | 4/4 | 5/37 |

Global normalized character edit distance 19/151 (12.6%); the fourth utterance matched 哲学, ラテン, 聖書 and 注目. Its cues were 34.82–39.68 and 39.68–40.76s. Removing final-utterance cues failed the tail gate as intended. The last cue does **not** reach 43.05s; this establishes coarse utterance presence, not sample-, word-, or frame-complete speech recognition. Actual distinct native CLI elapsed 52.74s, peak RSS 3,121,664 KiB; neither figure predicts performance on a Galaxy S24 Ultra.

## Known repeated-utterance failure localized before SRT export

The old 41s repeated fixture again produced the same 5 cues / 125 text IDs and final cue end 29.04s. Its fourth copy starts at 32s and is physically present: all 144,000 final PCM samples were bit-identical to the 9s source in the actual terminal native window. 442/450 20ms blocks exceeded 10% of that source's peak block RMS (an energy observation, not VAD). All text from the raw final generation was committed, and concatenated native SRT text equalled concatenated raw window text; the renderer did not discard a second copy.

An independent native probe re-encoded the exact terminal window. Its pinned baseline raw IDs matched the actual JNI capture token-for-token. All following runs shared **one encoder activation**, same checkpoint, beam, prompt, suppression, hardware and precision. Only the two listed decoding controls changed, as a diagnostic:

| Treatment | Text IDs | Occurrences of each of 多く / 海外 / ギャップ / 入学 | Raw timestamp tokens, seconds relative to final window |
| --- | ---: | ---: | --- |
| Upstream Balanced: n-gram 3, penalty 1.5 | 43 | 1 each | 0, 8.40, 8.42, 10.42 |
| Disable n-gram ban only | 43 | 1 each | identical raw IDs |
| Remove repetition penalty only | 43 | 1 each | 0, 20.00 |
| Remove both | 86 | 2 each | 0, 10.00, 10.00, 20.00 |

This demonstrates an interaction in this **single repeated-window case**, not a blanket 30s cutoff, an SRT renderer defect, or a production-safe decoding change. A longer raw terminal timestamp alone did not recover the repeated words. Even the two-copy control missed the chosen 帰国 anchor. The [upstream Balanced configuration](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798/whisperjav/config/components/asr/faster_whisper.py#L278-L322) specifies both controls for a reason; the app has not silently weakened them to pass a fixture.

**Next:** preserve this counterexample; compare genuine upstream scene/VAD grouping on repeated natural speech before recommending a separate, transparent recovery or review option. The actual Android job, device timings, complete acoustic/corpus coverage, and an install-over compatible release are separate gates. No user recordings, model artifacts, new main changes or APKs were published here.
