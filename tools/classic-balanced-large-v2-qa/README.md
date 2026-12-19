# Large-v2 host QA (not an app path)
 
This test-only gate pins the exact four files of the MIT-licensed
[Systran/faster-whisper-large-v2](https://huggingface.co/Systran/faster-whisper-large-v2/tree/f0fe81560cb8b68660e564f55dd99207059c092e)
checkpoint. It also uses pinned Faster-Whisper tokenizer, Mel, suppression
and word alignment code from commit ed9a06cd89a93e47838f564998a6c09b655d7f43.
The neutral Japanese input is from the existing private CC BY 4.0 FLEURS QA
fixture at 01dd5115cc319bd027660a73f8174894aa9998aa,
`tools/classic-ct2-qa/neutral-ja.f32`. No waveform, weights, or generated
subtitle text is distributed by this gate.

Use Python 3.12, ctranslate2 4.8.3, tokenizers 0.21.4, and NumPy.
Load models only from a private, unmodified scratch directory. This probe
is not a lock against a concurrent writer replacing files after verification.

```sh
(cd proof && python -m unittest -v)
python proof/run_large_v2.py model upstream neutral-ja.f32 --options-only
python proof/run_large_v2.py model upstream neutral-ja.f32 --compute-type float32
python proof/run_large_v2.py model upstream neutral-ja.f32 --compute-type int8_float32
```

Run the precision commands as separate Linux processes on the same host. Both
use the same pinned checksummed bytes and decoding parameters. Compare the
reported effective type, duration, peak RSS (including model conversion), elapsed
time and alignment counters. The probe rejects a fallback rather than reporting
it as INT8; success does not imply transcript identity or quality parity. Do not
ship a mobile precision change based only on these host results.

Each full invocation checks actual CPU CT2 decoding and measured Japanese DTW
word alignment on a single licensed input. It does not verify Android ABI,
S24 Ultra runtime, phone memory, word-driven long-form seek, semantic scene
offsets, model delivery/UI, or finished Balanced parity. The existing Tiny
preview and default transcription are unaffected.
