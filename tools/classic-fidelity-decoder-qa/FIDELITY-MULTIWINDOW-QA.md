# Classic Fidelity: one original multi-window Japanese clip

This diagnostic asks what happens **after** a first decoded window. The source audio
is supplied directly to the decoder as one clip, not pre-split at the reference's seeks.
This is not a claim that normal FireRed VAD would produce a 43.05 s group. Kotlin selects each input slice itself,
running the debug-only Tiny beam, word alignment, committed-segment postprocessing
and the next-seek rule. Reference decisions are compared afterward.

## Sources and fixed input

- [Pinned OpenAI Whisper transcribe loop](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/whisper/transcribe.py#L267-L510),
  MIT. The reference runs that loop on the named multilingual Tiny checkpoint
  (75,572,083 bytes); it observes the locals and alignment return values without
  substituting the decoder, word cuts, aligner, skip decisions or cursor.
- Four complete neutral Japanese validation utterances from [Google FLEURS](https://huggingface.co/datasets/google/fleurs) ([CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)), originally 16 kHz.
  [Pinned preparation/provenance](https://github.com/immoazzem/Studio-Subtitle/blob/f29c2de62424ed92a01d53005acafe6ba9823c9f/tools/classic-balanced-large-v2-qa/prepare_distinct_fleurs.py):
  rows 2, 3, 9 and 11, separated by 0.75 s digital silence; **688,800 samples (43.05 s)**,
  SHA-256 `8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329`.
  No time compression, VAD packing, user recordings, synthesis, music, transcript
  prompts or new large-model download.
- Japanese transcription; FP32; beam 2, patience 1, temperature 0, previous-text
  conditioning disabled, word timestamps on, no-speech threshold 0.72,
  log-probability threshold -1.0. The two actual lanes use the JNI MEL and
  independently computed PyTorch MEL, respectively. Both run the decoder,
  alignment and word postprocessor on the features selected by their own cursor.
  A separately labelled **frozen-source** lane, not counted as inference,
  isolates state-machine errors from front-end or model differences.

## What is compared

For every yielded window: original seek and read length, prompt IDs, all raw
winner IDs, no-speech probability, average log-probability, strict skip,
all uncommitted IDs, next seek, reset boundary, committed history length,
and last speech time. For each exported diagnostic record: segment ID, owning
seek, decoded text and IDs, segment clocks, and every word, clock and probability.
The final text and exact history must agree; an unadvancing cursor cannot be
patched with a heuristic. Fixed comparisons: exact IDs/text/ownership, times
within 1e-12 s and probabilities/average log-probability within 1e-4.
The supplemental focused JVM tests distinguish a rescued high no-speech decision
from a true skip, equality at both thresholds, repeated uncommitted-tail input,
blank/instantaneous segments, prompt reset after temperature > 0.5, and a
non-advancing loop. A synthetic branch test is not evidence it occurred on
the 43.05 s real recording.

## What it does not establish

This is not WhisperJAV large-v2 parity, a handset run, an FP16/GPU profile,
default-preset integration, production subtitle export or an install-over update.
Temperature fallback, clip intervals, timestamp-token prompts with previous-text
conditioning, speed/generalization to other recordings, restoration of group
times to the original media, and final WhisperJAV postprocessing need separate
coverage. Model weights, graphs, and the input recordings are not in the APK.

## Measured ARM64 result

[Source ca726cad945fbfe8ea4276d28a953e221bea7945](https://github.com/immoazzem/Studio-Subtitle/commit/ca726cad945fbfe8ea4276d28a953e221bea7945)
· [native ARM64 job 159827837005](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51702749794/job/159827837005).

| Window | Original input (10 ms frames) | Next seek | Sampled IDs | Committed IDs | Deferred IDs | Committed segments | Prompt reset index | Last speech |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| 1 | 0 + 3,000 | 1,988 | 65 | 64 | 1 | 2 | 64 | 19.88 s |
| 2 | 1,988 + 2,317 | 4,305 | 86 | 86 | 0 | 4 | 150 | 40.84 s |

The next input starts at **19.88 s, not 30 s**. Across the overlap, both real-model
lanes and the frozen-input control matched the official outputs: 150 committed
IDs, 6 segments and 124 final word records. The one discarded trailing ID in the
first window was a timestamp boundary, not speech text. Both prompts were empty;
neither real window was skipped. The synthetic tests, not this recording,
exercise deferred *text*, true no-speech skip, and the high-temperature reset.

| Maximum absolute difference vs official source | No-speech probability | Average log-probability | Word probability |
|---|---:|---:|---:|
| JNI MEL + native Tiny | 5.58e-6 | 3.91e-5 | 1.18e-5 |
| Official MEL + native Tiny | 5.98e-6 | 3.92e-5 | 1.02e-5 |

Values are rounded upward. The final assembled text, cue/word counts, timestamps
and source ownership passed the strict comparisons, not an assessment of speech
recognition accuracy. The 25 focused/inherited JVM checks passed on ARM64 and in
the local compile. The previous controlled timing differential (162 cases,
including 54 with a deferred tail) also remains in this job.

**Additional local source differential (not a real-model or hosted skip):** after
one accepted three-token window, evaluate a second 3,000-frame decision. Cross
both previous-text settings; temperatures 0, .49, .5, .51, 1; no-speech
probabilities 0, .71, .719999999999, .72, .720000000001, .73, 1; and average
log-probabilities −2, −1.000000000001, −1, −.999999999999, −.5, 0.
Execute the original pinned transcribe AST's no-speech branch (including its
`continue`) and prompt-reset condition independently of Kotlin. Compare each
tuple `skipped, nextSeek, resetSince, historySize, promptSize` to the compiled
debug state machine. **420/420 tuples matched** (90 skipped, 330 retained);
ordered tab-separated output SHA-256
`b9d5ad3eb4f3d4401bd35071b820832eac694118f3b73c2d26c3a976c280bd1d`.
This probes state transitions; it does not assert that the real FLEURS recording
contained a skipped window or that conditioned acoustic decoding was exercised.

[Android job 159830084816](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51702749794/job/159830084816) passed unit tests, lint, debug assembly and APK checks on the same source: all seven diagnostic classes present, ARM64 native libraries with 16 KiB-compatible LOAD alignment, and no bundled ASR weights/graphs. The first Android attempt stopped before tests on a transient HTTP 503 for its hash-pinned small detector; only Android was retried, without changing source. No phone inference, signed deliverable or production preset was enabled. Next: verify the WhisperJAV wrapper's filtering and restoration of group-level segment times to the original timeline, retaining the unmodified raw diagnosis separately.
