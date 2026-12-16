# Disposable Android combined Chronos timing QA

Base: `5fa2f54e2c9312bdac06ac14a7cb7bbbdc4a0089` plus the production combined timer/aligner candidate.
Do not merge or publish any test fixture. Place this folder's two shell scripts, Kotlin instrumentation
and PCM in `scripts/combined-timing-android-qa/` on a disposable QA checkout; place its YAML under
`.github/workflows/`. Run manually on a separately authorized branch, or invoke both shell scripts
from an isolated source checkout with booted Android 15 x86_64 emulator (6 GiB). No owner media.
The Kotlin fixture is injected only into `app/src/debug`; the build supplies x86 production speech JNI
and AndroidX libraries, not the x86 translator.

The exact fixture is Google FLEURS `ja_jp` validation row 0
([dataset and attribution](https://huggingface.co/datasets/google/fleurs), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)), converted by the
native test worker to mono 16 kHz float32 little-endian PCM. The scripts verify both model bytes and
digests against their official pinned releases. Alignment is real fixed-text wav2vec2-ja; its cache is
explicitly cleared before the real Whisper Small timer opens. Exact stored Japanese text is split only
after ことで、; expected timer onsets 196 and 574cs, second cue aligned at 566cs + the timeline offset.
No ORT or translation is involved. Right edge and text must be preserved; malformed timer input
must return a single aligned cue preserving text/end.

Host check: install official `crispasr==0.8.58` with NumPy, then run `host-oracle.py ALIGNER_GGUF
WHISPER_BIN` from a scratch directory. This writes binary native-format host measurements. Compile
`HostCheck.kt` against the candidate's Kotlin mapping files (see source imports), then pass it the
path to neutral-ja.f32 from the measurement directory. Host proof does not establish Android build,
runtime/performance on an S24, release packaging, long audio behavior or UI visibility.
