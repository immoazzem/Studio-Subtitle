# Classic Fidelity: distinct official FireRedVAD input and DFSMN candidate QA

Cumulative child of the verified Fast debug checkpoint
`39caccad4edc48f1b0cbb4c2989ec2635df0fa98`. This does **not** activate
Fidelity in regular/debug project jobs. No CT2/GGUF/Silero fallback, normal
subtitle output, large model fetch, release, main merge or signing.

## Source and dependency contract

- WhisperJAV v1.10.4 exact source `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c`,
  [MIT](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/LICENSE).
  `config/legacy.py`, `segmenter_presets.py`, `fidelity_pipeline.py` and
  `whisper_pro_asr.py`: default Semantic uniform 28s minimum / 240s maximum
  all sensitivities (snap 6, cluster 22), actual external segmenter
  `firered-vad`; deliberately ignore resolver legacy Silero params behind
  the constructor firewall. Default native language Japanese, CLI default
  aggressive, no speech enhancer in scoped input path.
- [Exact CPU requirement lock](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/installer/locked/requirements_cpu.txt):
  OpenAI Whisper commit `5f86d1d86363843179951550570367b37c5d6f78`, PyTorch
  2.11.0 (CPU wheel 2.11.0+cpu), fireredvad 0.0.2, Kaldi native-fbank 1.22.3,
  kaldiio 2.18.1, soundfile 0.12.1, NumPy 2.5.2. Package metadata may differ
  from its internal `__version__`; exact wheel SHA is pinned.
- [OpenAI Whisper](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/LICENSE)
  MIT code and weights. Default multilingual large-v2 **PyTorch checkpoint**
  SHA256 `81f7c96c852ee8fc832187b0132e569d6c3065a3252ed18e56effd0b6a73e524`
  from exact `whisper/__init__.py`, separate from prior CT2 cache.
  No large-v2.pt download/transform is authorized or performed. OpenAI Whisper
  is a distinct decoder/timestamp path, not the existing Balanced or
  Fast/Faster CT2 decoder. Scoped declared options: beam 2, best_of 2, patience
  1.0/1.2/1.0, compression ratio 2.2/2.4/2.2, logprob -1.0, no-speech
  .54/.71/.72, single temperature 0.0, no previous text conditioning,
  initial timestamp option 0.0, word timings, post-model filter enabled,
  requested FP16 (actual OpenAI CPU transcribe forces FP32). The wrapper has
  an explicit minimal-parameter retry; not implemented here.
- [Official FireRedVAD](https://github.com/FireRedTeam/FireRedVAD) source/weights
  Apache-2.0. Offline DFSMN source wheel exact SHA256
  `7aca392e5d6ab22add80f5920561928bf2cd4adc7474b6d20952257941a11cf5`.
  Original authors credited in wheel and code (Xiaohongshu, Kaituo Xu,
  Wenpeng Li, Kai Huang, Kun Liu); full license retained beside this doc.
  WhisperJAV fetches moving HF revision; this QA explicitly pins the observed
  official [offline model revision](https://huggingface.co/FireRedTeam/FireRedVAD/tree/3ffcd1a5a7315fd049e1826736677b37a9ca6043/VAD)
  `3ffcd1a5a7315fd049e1826736677b37a9ca6043`.
  Exactly 2,368,049-byte model SHA `63f4fb1b00a6b8607c118dd48efc18d5e40d67d99b7bf9aa7a8d61540cf23d71`,
  1,311-byte CMVN SHA `c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473`.
  No Stream-VAD or other model; no bundled weights. Source files validated
  from wheel; official Torch model loads safely with weights_only=True and
  only argparse.Namespace allowlisted, strict state dictionary.
- [Kaldi native-fbank](https://pypi.org/project/kaldi-native-fbank/1.22.3/)
  Apache-2.0. Actual FireRed AudioFeat input is normalized mono PCM16 file at
  16kHz, 25ms/400-sample frames, 10ms/160-sample shift, snip_edges true,
  no dither, 80 fbank bins, official CMVN, FP32 [1,T,80] -> [1,T,1] offline
  probability tensor. Max official chunk 30,000 frames; bounded QA ≤120 s.
  Zero/one frame never silently called silence (official squeeze returns
  scalar or fails); candidate export traces offline lookahead for T≥2 only.

## Implemented bounded stage

Pure Kotlin exact official FireRed 0.0.2 causal smoothing with progressive
initial averages, inclusive threshold, four-state dwell logic, start correction,
short gap merging, long speech split at the original probability minimum
(using upstream rounded timestamp→truncated frame behavior); preserve raw and
padded spans and native confidences. Profile thresholds .5/.4/.3, min
speech/silence 25/20/15 frames, max speech 700/600/500 frames, no upstream
extend, external 50ms leading and 250/150/100ms trailing pads, 1s grouping
gap, 7/6/5s max group and min group disabled. Preserve upstream allowance
for the initial padded segment exceeding group cap; no invented trimming.
The Fidelity input plan separately maps frozen Semantic padded scenes
with rounded historical offsets, exact physical sample geometry and original
**continuous** WhisperPro group PCM (within-group silence preserved), not
Fast speech compaction. OpenAI encoder geometry recorded as content MEL
floor(samples/160) plus 3000 padding frames, crop content MEL then pad encoder
MEL to 3000; actual numeric OpenAI MEL/decoder/timing not implemented.

Official small model candidate isolated Java ORT loader from caller-pinned
graph SHA, exact Float32 tensor shapes and finite probabilities. Hosted
temporary official model export + reference features; Android native
Kaldi fbank/CMVN **not implemented**, no app source ingestion entry point.
No default Fidelity preset, transcription, cleanup or final SRT.

## Local proof

Five JVM tests passed (first missing API tests red, then green). 120 synthetic
cases (40 per sensitivity) derived from actual pinned FireRed wheel methods,
WhisperJAV backend, grouping and original WhisperPro _transcribe_vad_group
with only the ASR call intercepted to compare complete contiguous source PCM
CRC. Exact frame decisions, raw timestamps, padded samples, group boundaries,
offset and PCM bytes; confidence tolerance 2e-7.
Regenerated fixture byte-identical with NumPy 2.3.5 and exact locked 2.5.2.
Compressed fixture SHA256 `3505674e3f5115edd845004dcf4c2b4cae7435d01acb9a2a9898194763e80fd0`.
Additional tests verify immutable overlapping scene input, frame count
invalid-probability/cancellation gates, exact graph SHA and feature geometry.

## Hosted proof pending

Standard public ARM64 native Java ORT run will safely export the small official
model in temporary space, require reproducible graph bytes, compare actual
Torch and Python ORT probabilities, then native Java ORT on host-prepared
official Kaldi+CMVN features and exact Fidelity source decision/group data.
Compare actual pinned Semantic vendor/adapter on licensed neutral Google
FLEURS speech with long silence, quiet speech, silence and small edge inputs.
Full Android debug test/lint/assemble + ARM64 native ABI, no weights.
No handset test, production signing or actual OpenAI ASR claim.
