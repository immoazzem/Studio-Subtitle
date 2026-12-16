# ChronosJAV Android preview: scope and verification

Reference: [WhisperJAV v1.10.4, commit 18d29a5](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c). This is **not desktop parity**. The selectable Android preview implements the real **FireRedVAD + VAD-only + regroup-off** configuration on the CPU by default, using a bounded, overlapping VAD scan. Japanese forced alignment is an opt-in timing preview and does not replace the default. The standalone desktop default instead uses WhisperSeg and Semantic scenes; the Anime Ensemble second pass can use TEN.

| Component | Android preview | Still missing or different |
|---|---|---|
| Generator | Anime-Whisper Q5 and Qwen3-ASR 1.7B Q4_K, native through pinned CrispASR | Desktop uses PyTorch checkpoints, a wider model menu, and some Qwen assembly/context controls. |
| Frame model | Pinned FireRedVAD frame probabilities; asymmetric pads, sensitivity and grouping rules separately for Anime/Qwen; 200 ms leading silence for Anime only | GGUF FireRed front end uses bounded overlapping windows; matching thresholds do not promise identical probabilities or boundaries. WhisperSeg is available as a separate pair of presets; TEN and desktop DSP are not ported here. |
| Timing | VAD-only by default. Optional CPU wav2vec2-ja or Whisper Small DTW refines Japanese cue starts while keeping the VAD end; unusable timing preserves the existing cue. | Combined timing is a regroup-off preview. Full-scene/SRT-source/manual framing, interpolation and full alignment-sentinel parity are not included. |
| Output | Separate raw Japanese pass-1 SRT; Anime cleanup for repeated phrases, punctuation and ellipsis; optional whole-cue token filter on both routes | Qwen uses a passthrough generator cleaner on Android (equivalent to turning the Qwen assembly cleaner off). English is a separate project action after recognition; there is no video burn-in. |

A desktop comparison can explicitly select --mode qwen, --qwen-generator anime-whisper, --qwen-segmenter firered-vad, --qwen-scene none, --qwen-framer vad-grouped, --qwen-timestamp-mode vad_only, --qwen-timing-model none, and --qwen-regroup off. For Qwen use --qwen-generator qwen3 and --no-qwen-assembly-cleaner with the same timing choices. Android windowing and its weights still differ, so identical output is not expected.

## Optional WhisperSeg detector

The two **+ WhisperSeg** presets add the [upstream 119 MB WhisperSeg model](whisperseg-android.md) through Android ONNX Runtime. The FireRed presets above are unchanged. The optional WhisperSeg detector uses the same Android recognition weights. TEN and alternate desktop timing are not included.

### Optional Semantic scenes

Choose a **+ WhisperSeg** ChronosJAV preset, then select **Semantic scenes** in Pipeline. Fixed windows remain the default. Semantic analyzes the waveform offline before detecting speech separately inside each scene. It uses the upstream Chronos bounds, nominally 12–48 seconds, and preserves source timeline offsets. The processed track resolves overlaps at scene boundaries; the raw Japanese track retains its recognized timing and text.

Long files may require about 903 MB of app-private scratch plus a 256 MiB free-space reserve. Processing is limited to about two hours of source audio and five minutes of active scene analysis; pausing does not count against that time. If a limit is reached, Studio reports it and lets you split the source or choose fixed windows. Android emulator QA verified routing through the actual WhisperSeg model; feature-length Galaxy S24 Ultra performance has not been measured.

### Optional Auditok silence scenes

Choose **Auditok silence scenes** with a **+ WhisperSeg** preset. It uses the pinned WhisperJAV
two-pass silence detector on Studio’s 16 kHz mono checkpoint, without adding a model download.
The first pass finds chapter boundaries, and the second splits long chapters. Short pieces are
joined to neighboring scenes where possible; a chapter that has no fine regions uses the
upstream fixed-length fallback within that chapter. WhisperSeg then finds speech inside each
scene and keeps offsets on the source timeline.

This is the upstream Chronos safe-chunking default configuration without optional DSP enhancement.
A completely quiet file yields no Auditok scenes; the app does not silently change the selected
scene mode. Fixed analysis windows remain the default.

## Optional Whisper timestamp model

Choose a ChronosJAV recognizer, then **Whisper timing model** under Subtitle Timing. The additional
488 MB download is the exact multilingual Whisper Small from the desktop timing manifest. Studio closes
the recognizer first, then reads the original speech-group audio. When Whisper finds a reliable onset
later than the current display start, only the start of that cue moves. The recognized text, cue end,
and Raw Japanese SRT do not change.

**VAD-only** remains the default. The Whisper timer is separate from the Japanese forced aligner.
To use both models together, choose the separate combined preview below.
A timing error or low available RAM leaves existing cue times intact and is noted in the job result.
The timer adds a second inference pass and is not a speed preset.

## Optional combined alignment and cue splitting

Choose **Alignment + cue splitting · Preview** in a ChronosJAV pipeline. It uses both
wav2vec2-ja and Whisper Small (720 MB combined) and loads them one after the other, after the
recognizer closes. The aligner supplies text timestamps; Whisper supplies an onset signal, not
replacement text. The preview can split a speech group at a punctuation or Japanese text break
supported by those timings. The last piece keeps the speech group's end. The raw track is untouched.

If alignment cannot be trusted, the group remains unsplit. If Whisper timing is unavailable,
the app keeps alignment when usable or the original speech-group timing. VAD-only remains the
default. This is the regroup-off Android preview, not desktop interpolation or scene-wide
alignment recovery, and it adds two model passes.

## Optional Japanese timing

Choose either ChronosJAV recognizer in **Pipeline**, then select **Japanese forced alignment** and download the extra 232 MB model. For a two-pass setup the timing choice applies to both ChronosJAV passes, not other ASR paths. The default needs no extra model. The recognizer closes before timing loads. The progress display and background notification report the alignment stage and current cue separately. The first-pass Raw Japanese SRT keeps its original VAD timing and text regardless of this setting.

This path uses the pinned [wav2vec2-ja Q4_K GGUF](https://huggingface.co/cstr/wav2vec2-large-xlsr-53-japanese-GGUF/tree/16c3b21fe7858426806f4bf795578497e0b5dad2) with the CrispASR alignment ABI. It uses measured onsets only when the native character mapping fully covers the spoken text, is monotonic and within the group, and passes basic plausibility checks. Short, incomplete, invalid or collapsed results keep their original cue timing. Forced alignment is not speech recognition or a confidence score; even wrong text can get plausible timing. It is not suitable for verifying transcripts. Cancellation is checked between cues. The original desktop aligner also supports other framing and timing-model paths that Android still lacks.

## References and verification

Sources: [desktop Chronos VAD defaults](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/chronosjav_vad.py), [timing choice](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/chronosjav_timing.py), [orchestration](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/modules/subtitle_pipeline/orchestrator.py), [Qwen pipeline](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/pipelines/qwen_pipeline.py), [Qwen3-ASR](https://huggingface.co/Qwen/Qwen3-ASR-1.7B), [pinned Q4_K conversion](https://huggingface.co/cstr/qwen3-asr-1.7b-GGUF/tree/e03b1343bb603f92efe9318381465c080634f4f6).

Verification: Kotlin VAD and cleaner tests use pinned upstream behavior. The exact Qwen quantized model passed a Linux x64 JNI test on a Japanese speech sample. A separate Linux x64 JNI test with the exact wav2vec2 model timed 46 Japanese characters on a 9-second FLEURS sample, preserving punctuation in the text. Its load and alignment took about 2.4 seconds in that host test. The combined Linux Kotlin/JNI path also ran real FireRed and Qwen on that clip, refining both cue starts (1.620 → 1.800 s and 5.620 → 5.680 s) while retaining raw timing and final cue ends. Neither test is a phone benchmark. On Galaxy S24 Ultra, compare both passes on a permitted clip, check cue boundaries and raw Japanese export, and record wall time, RAM, and thermal behavior. The Qwen weights are about 1.61 GB and can take longer than compact Anime Q5.
