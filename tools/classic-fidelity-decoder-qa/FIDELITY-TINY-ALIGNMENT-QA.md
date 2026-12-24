# Classic Fidelity: named Tiny word-alignment QA

Scope: **raw, per-window** Japanese word/token times from OpenAI Whisper's
[find_alignment](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/whisper/timing.py).
This is a debug diagnostic, not a user-facing transcription/export preset.
It builds on the [complete beam-2 test](FIDELITY-TINY-BEAM2-QA.md).
The fixture, source, checkpoint and tokenizer licenses/provenance are in the
[forward-path report](FIDELITY-TINY-DECODER-QA.md).

## What the test does

1. The reference calls the **named** official `whisper.load_model("tiny")`
   from its verified local checkpoint cache. Loading by file alone would select
   12 constructor-default cross-attention heads. The official named
   multilingual Tiny mask selects only six (zero-based): **2:2;
   3:0,2,3,4,5**. Capture the unmodified reference's six raw QKs, DTW input
   matrix and returned path, and all word records, including probabilities.
2. Independently, Kotlin obtains the finalized text from its own genuine
   beam-2 recognition; it never receives the oracle text as alignment input.
   The alignment query is SOT + Japanese + transcribe + no-timestamps +
   text-only IDs + EOT. No recognition prompt or timestamp token enters
   that query. Use ORT with the fixed-hash encoder/decoder and a temporary
   third FP32 graph for the six selected cross-attention outputs. The
   decoder/encoder and third graph are never APK assets.
3. Crop each head's raw attention to the real content (`melFrames / 2`)
   **before** time softmax. Normalize across *all* query rows using population
   standard deviation; apply the seven-frame reflect-padded median filter,
   average heads, then discard SOT/JA/transcribe and final EOT rows.
   The source's strict DTW tie order is preserved. Group Japanese UTF-8
   token fragments, including split multibyte characters; the pinned
   tokenizer's empty-byte rank 50256 is not EOT. Compute intervals at 20 ms
   per tick and word confidence from the text-only probability denominator.
4. Test the neutral nine-second Japanese clip and a one-second prompted
   silence probe, each via actual JNI PCM frontend and reference MEL.
   The silence case is deliberately diagnostic, not a subtitle to emit.
   Every DTW pair, exact word bytes, owning token IDs, and start/end ticks
   must match the independent source. Predeclared absolute numeric bounds:
   raw QK 0.01, filtered DTW input 0.001, word probability 0.0001. These
   are tolerances, not bit equivalence. Nonfinite/degenerate matrices,
   unsupported prefixes and malformed/ambiguous UTF-8 fail closed.
5. The Android workflow also runs app unit tests, lint, debug APK assembly
   and ABI checks (including 16 KiB LOAD alignment and no weights in APK).
   This is **not** an inference session on Android.

Temporary selected-QK graph: 113,192,139 bytes; SHA-256
`5cf35c2defab37df3d68095f663d333ea2f9c54dce84d584caa434ca2a9f645d`.
Upstream code/weights MIT ([notice](../../app/src/main/assets/notices/OPENAI-WHISPER-LICENSE.txt)).
Run the full reference and actual Kotlin comparison on Linux ARM64 with
`bash tools/classic-fidelity-decoder-qa/run_host.sh NEW_TEMP_DIR`.
No release/main merge, signed APK, large-v2 weight transfer or handset claim.

## Why word confidence uses FP32 lanes

The pinned [PyTorch CPU softmax](https://github.com/pytorch/pytorch/blob/70d99e998b4955e0049d13a98d77ae1b14db1f45/aten/src/ATen/native/cpu/SoftMaxKernel.cpp#L61-L91)
reduces float exponentials in [architecture-width lanes](https://github.com/pytorch/pytorch/blob/70d99e998b4955e0049d13a98d77ae1b14db1f45/aten/src/ATen/cpu/vec/functional_base.h),
followed by a horizontal float sum and float reciprocal. A Double denominator
is a closer approximation to real arithmetic but **not** to the named
reference's supervised confidence. Before the fix, freezing the original
supervised logits still missed the ARM64 probability by 0.000114679.
No change of ONNX graph or relaxation of the 0.0001 end-to-end bound fixes
that arithmetic mismatch. The ARM target uses the NEON four-lane case;
CPU QA records and explicitly checks the actual reference ISA. A separate
frozen-logit test limits arithmetic-only probability error to 0.000001.
The reference-encoder/logit seams are diagnostics only; accepted full
word results still come from native or reference MEL through the whole
independently executed Kotlin recognition/alignment pipeline.

## Verification on this branch

Tested source: [`0a5eba80510c9f0cec54fa83bbc4088198fbb364`](https://github.com/immoazzem/Studio-Subtitle/commit/0a5eba80510c9f0cec54fa83bbc4088198fbb364), [public run 51688729957](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51688729957). Both jobs passed.

- [Native Linux ARM64 job 159781639113](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51688729957/job/159781639113): 15 JUnit tests passed. The 9-second neutral Japanese window aligned 47 text tokens into 42 raw words (497 DTW pairs); the 1-second prompted silence diagnostic aligned six tokens into six words (56 pairs). Both cases ran twice: real JNI MEL from PCM and reference MEL. Across all four paths, **1,106 DTW pairs, 96 word/token/time records and 106 input text IDs matched**. These are repeated-path counts, not 96 independent examples. All 1,134,000 selected raw QKs and 43,900 DTW input cells were compared. Worst absolute differences: QK 0.004031659, normalized matrix 0.000042916, word confidence 0.000014127. The frozen official-logit seam differed by at most 0.000000030. All within the original bounds.
- Local x86-64 AVX2: same discrete decisions and 15 tests passed; maximum raw-QK difference 0.000808239, matrix 0.000019789, full word confidence 0.000005484, frozen-logit confidence 0.000000060. The temporary alignment-graph digest matched across independent local and ARM64 exports.
- [Android job 159781639387](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51688729957/job/159781639387): app unit tests, lint and debug APK assembly passed. Packaging checks verified all five diagnostic bytecode classes and ARM64 ELF LOAD alignment of at least 16 KiB for ORT / ORT JNI / native log-MEL, with no tiny graph or checkpoint in the APK. No Android device inference in this job.
- Red → green: the [first ARM64 run](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51687482738/job/159777479133) rejected a confidence beyond the original 0.0001 limit. [Isolation run](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51688185887/job/159779844850) reproduced a 0.000114679 error even with frozen official logits. A synthetic one-dominant-logit regression also failed before the FP32-lane fix (0.99987525, expected ARM64 0.99990642). No tolerance was widened. The full native timing results above use no frozen logits, word labels or reference path as inputs.

## What remains

These are not the final segment-level times produced by upstream
`add_word_timestamps`/transcribe: punctuation merging, word duration and
segment-edge corrections, committed versus pending tail text, multi-window
seek, WhisperPro group offsets and postprocessing are separate stages.
The intended large-v2 has a **different** alignment mask. No evidence here
establishes large-v2 efficiency, S24 Ultra inference, signed update, or
recognition quality across users.
