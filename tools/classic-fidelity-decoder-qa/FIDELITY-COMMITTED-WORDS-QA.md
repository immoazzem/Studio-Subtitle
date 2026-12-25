# Classic Fidelity: committed-window word timing (diagnostic only)

This checks a specific transition in the OpenAI Whisper path: **given one
decoded window**, what text gets aligned now, what is left for later, and
what word/segment times does the original implementation return? It does
not switch on production transcription or export. WhisperJAV's own
[WhisperPro group wrapper](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/modules/whisper_pro_asr.py#L431-L503)
passes the contiguous group audio into OpenAI Whisper's transcribe method;
the later group-to-source timestamp restoration is a different step.

The implementation is debug-only Kotlin. The numerical reference is
[OpenAI Whisper `timing.py`](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/whisper/timing.py)
and the [single-window section of `transcribe.py`](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/whisper/transcribe.py).
Both files and `utils.py` are hash-checked. Original MIT notice and model,
audio and tokenizer provenance are in the [alignment report](FIDELITY-TINY-ALIGNMENT-QA.md).

## Decisions under test

1. A pair of adjacent timestamp tokens closes a slice. If the output ends
   in a single timestamp, the final slice is also committed. Otherwise
   the trailing slice, **including its uncommitted text**, is retained
   as pending and never sent into this window's alignment query.
2. Compute the median of nonzero raw word durations and apply the upstream
   sentence-boundary adjustments. Prepend/append punctuation using
   Whisper's two ordered passes and Python string membership semantics.
   The receiving raw word retains its timing and confidence; a punctuation
   mark does not extend that word merely because it moved.
3. Consume whole merged word groups when assigning them to timestamp
   segments. Do not split a group just because a cut fell inside it.
   Retain each source segment's original token list separately.
4. Round the offset raw clocks at the same stage as NumPy, not after
   all corrections. Run upstream pause, first-word and last-word rules;
   preserve both final segment and word bounds, the word-end seek
   override and last-speech value. The reported seek is an observed
   source decision, **not permission to advance a production scheduler**.

## How the test avoids comparing two copies of the same translation

- Python executes the actual timestamp-slicing statements from the pinned
  `transcribe` AST and calls the official `add_word_timestamps` function.
  It executes the original word-end seek and last-speech statements using
  the official `get_end`. No handwritten Python equivalent of those
  decisions serves as the reference.
- On the neutral Japanese speech and prompted-silence diagnostics, the
  official side runs the **actual named Tiny model and aligner**. Kotlin
  independently decodes each window, selects committed token IDs, aligns
  them via the real graphs, and runs the timing stage before it reads any
  expected result. Both the reference-MEL and native PCM/JNI-MEL input
  paths are exercised. Silence is a diagnostic, not a subtitle to output.
- In 162 deterministic model-free cases only `find_alignment` is replaced
  with controlled raw words. The window slicing and all official
  postprocessing still execute. The cases deliberately include unfinished
  tails, empty/zero-duration words, long gaps, multiple timestamp spans,
  nonzero seek, nested punctuation and token groups crossing boundaries.
  Word text, original span token lists, pending IDs, and seek are compared
  exactly. Start/end differences must be <=1e-12 seconds; the inherited
  full-model confidence limit is 0.0001 (zero tolerance in synthetic cases).
- Run `bash tools/classic-fidelity-decoder-qa/run_host.sh NEW_TEMP_DIR`
  on Linux ARM64. The previous full decoding and alignment checks still run.
  The Android job runs unit tests, lint, debug assembly, class/ELF checks
  and checks that no model weights are in the APK.

## Limits

This is one-window postprocessing, before the full transcribe loop's
instantaneous/blank-segment clearing, silence decisions, prompt lifecycle,
multi-window progress/fallback, and group-to-original-audio restoration.
Agreement with a code reference is not a human quality score. Fidelity
large-v2 has not been validated by this Tiny test. It proves neither
native inference on an S24 Ultra nor a compatible signed APK update.

## Verified evidence

[Source `2d6da94778d468007623613dc0794e669b9d6a19`](https://github.com/immoazzem/Studio-Subtitle/commit/2d6da94778d468007623613dc0794e669b9d6a19) •
[run 51695099587](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51695099587) •
[ARM64 job 159802728619](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51695099587/job/159802728619).

| Input, tested with native-MEL and reference-MEL | Committed spans | Committed text IDs | Final word records | Last speech (s) | Next seek (10 ms frames) |
|---|---:|---:|---:|---:|---:|
| Nine seconds of neutral Japanese speech | 2 | 47 | 39 | 8.98 | 900 |
| One second of **prompted synthetic silence**, diagnostic only | 1 | 6 | 5 | 0.98 | 100 |

On both feature paths, text, token ownership and seek matched exactly.
Checked word/segment clocks agreed within 1e-12 s, and the largest confidence
difference was 0.00001413, below the unchanged 0.0001 limit. These short
real-model windows did **not** leave deferred text. The 162 controlled official
source cases exercised 259 spans, 612 word records and 134 deferred IDs
across 54 windows; 23 windows had a raw token group straddling a cut.
A local pre-fix comparator that retained unsmoothed/raw timing failed
all five new focused JUnit regressions. The hosted ARM64 run passed all
20 focused/inherited JUnit checks and the earlier raw-alignment checks.

The next bounded check is a genuine multi-window Tiny run: follow the chosen
seek into newly sliced MEL, compare no-speech skip and prompt reset decisions,
and confirm repeated tail text is reconsidered, without emitting it twice.
Keep source-group restoration and the large-v2/device gates separate.

[Android job 159802728198](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51695099587/job/159802728198)
passed unit tests, lint and debug assembly. The APK verifier found all six
debug entry classes including the new word timing stage, the expected
16 KiB-compatible ARM64 libraries and no ASR weights/graphs. This checks
packaging, not on-device recognition. Both CI jobs are green on the
source commit linked above; this subsequent change is documentation only.

Follow-up: [the genuine 43.05 s continuous Tiny differential](FIDELITY-MULTIWINDOW-QA.md)
checks two independently selected decoder windows and the final committed word timeline.
