# WhisperJAV preset compatibility

Reference: [WhisperJAV v1.10.4, commit 18d29a5](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c). Native runtime: [CrispASR v0.8.58](https://github.com/CrispStrobe/CrispASR/tree/v0.8.58). This is a feature checklist, not a claim of desktop-output parity.

## Runnable Android recipes

| Upstream row | Actual Android recognizer | Gap from desktop |
| --- | --- | --- |
| Whisper-Turbo-CrispASR | Whisper large-v3-turbo q8_0 and f16 through the pinned Whisper engine in CrispASR | Fixed analysis windows instead of Python semantic scenes; independent native FireRed implementation and partial cleanup; no full device parity measurement. |
| Whisper-Large-CrispASR | Whisper large-v2 q8_0/f16 and Whisper large-v3 q5_0/f16 through the same pinned C API | Same gaps. The larger f16 files still need memory and thermal tests on the target device. |
| Kotoba-CrispASR | Kotoba-Whisper v2.0 q5_0 and f16 through the pinned CrispASR Whisper engine | Same gaps. This is not the desktop `transformers` pipeline. |

These three upstream rows resolve to FireRedVAD Balanced by default. They use 3-second groups, a 300 ms grouping gap and 100 ms padding on each side; subtitles use native token times and sentence marks rather than a forced aligner or pause-based splitting. Android exposes Conservative/Balanced/Aggressive **for these rows**: FireRed probability thresholds 0.5/0.4/0.3 and minimum speech and pause durations 250/200/150 ms. The pinned native VAD analyzes overlapping bounded windows; WhisperJAV Python also has its own probability smoothing and maximum speech-segment split rules. Identical settings therefore do not imply identical chunks or subtitles.

The Android code accepts compatible model filenames; the downloadable variants are the ones in the app's pinned model catalog. It does not use the filename as proof of integrity. The model downloader verifies the expected byte count and SHA-256.

On the isolated [ordinary Whisper cue-timing checkpoint](qa/crispasr-spoken-cue-timing.md), all three rows use the shared corrected display-cue rule: closing marks remain text, opening marks travel with the next sentence, and timestamps come from spoken tokens rather than punctuation. The weight-free differential tests the line assembler, not full transcription parity or a released build.

The cumulative [cross-group duplicate checkpoint](qa/crispasr-cross-group-duplicates.md) also applies WhisperJAV's first post-stitch rule to the final display track: three or more identical consecutive lines with every gap below 600 ms and no overlap merge into one. The raw recognizer segment track stays separate. This is not the full desktop sanitizer or its change log.

The [within-cue checkpoint](qa/crispasr-within-cue-repetition.md) now applies the ordinary rows' repetition cleaner after that merge, without Classic’s 200-character cutoff. Model segments and early previews stay original; unrelated or merely similar dialogue is not removed by a new name or apology filter. See the checkpoint for the exact scope and the remaining desktop stages.

The [exact lone-cue checkpoint](qa/crispasr-exact-lone-cues.md) applies the strict whole-cue nonverbal rule after repetition on these three rows. It removes only empty/curated-punctuation cues or the exact ten-token list at that stage. A standalone `はい` or `うん` can be genuine speech and still be omitted from the display; use raw Japanese to retain the original. An acknowledgement inside a longer sentence is not a match. This is not the broader non-linguistic or mutable hallucination filter.

The [strict-list decision probe](qa/crispasr-strict-dialogue-decision.md) found that v1.10.4's ordinary hallucination stage removes both previously saved quoted cues and can change a word meaning “smiling face” into “face.” It is **not** enabled on the ordinary Android editable track. A separate strict export with a change report is a recommendation, not a shipped feature.

## Other upstream recognizer rows

| Upstream row | Actual desktop implementation / default | Required before claiming native parity |
| --- | --- | --- |
| Balanced | Faster-Whisper/CTranslate2 (Whisper large-v2 default); semantic scenes and built-in Silero VAD, v4.0 by default | CTranslate2-equivalent runtime and decoder/batching/VAD behavior; matching subtitle cleanup. Not a CrispASR profile. |
| Fast | OpenAI Whisper large-v2, with scene-based flow and stable transcription behavior | Port engine settings, scene routing, and stable segmentation; using same model weights alone is insufficient. |
| Faster | Turbo INT8 Faster-Whisper through stable-ts; whole-file path bypasses typical scene-wise flow | CTranslate2/stable-ts behavior, bounded mobile implementation preserving whole-file timing, benchmark. |
| Fidelity | OpenAI Whisper/WhisperPro large-v2 FP16, semantic scenes and default external FireRedVAD | Port WhisperPro decoder, scene flow, enhancer/VAD split and timing behavior. The current FireRed model alone is insufficient. |
| Transformers (HF) | Hugging Face long-form chunking, default Kotoba bilingual model | Equivalent runtime and tokenizer/chunking behavior; cannot substitute the Kotoba-CrispASR row. |
| ChronosJAV: Qwen3-ASR | PyTorch Qwen generator, WhisperSeg default outside pass-specific overrides; VAD-based timing by default, with optional alignment/reconstruction | Actual Qwen generator, WhisperSeg / FireRed / TEN behavior as configured, cleanup, timing and checkpoint/reconstruction. Do not map a Qwen GGUF model to ChronosJAV. |
| ChronosJAV: Anime-Whisper | Separate `litagin/anime-whisper` generator under the Qwen/Chronos pipeline, with separate WhisperSeg presets and pass-specific TEN option | Real anime model/runtime and generator-specific segmentation, cleanup and timing. Stock Whisper and Kotoba are not aliases. |
| Decoupled (CLI override) | Composable YAML-configured framing, generation, cleanup, alignment and reconstruction | Equivalent component registry and configuration validation. Not a picker alias. |
| XXL (Ensemble BYOP) | Invokes an external Faster Whisper XXL executable | Native replacement and upstream runtime/license review; desktop binary cannot be packaged as an Android engine. |
| Parakeet-CrispASR | Japanese Parakeet TDT, TEN Aggressive, 6 s groups / 1 s gap; native token timing and pause cues | TEN-VAD native integration, canonical model artifacts; non-Whisper token/pause assembly and validation. |
| Haas-CrispASR | Haas Japanese, TEN Aggressive, 6 s / 1 s; native token timing and pause cues | TEN-VAD, Haas runtime/model validation and cue handling. |
| ReazonSpeech-CrispASR | ReazonSpeech NeMo, TEN Aggressive, 6 s / 1 s; onset-driven output | TEN and the special onset-based cue rules; model/backend acceptance. |
| Qwen3-ASR-CrispASR | Qwen GGUF, TEN Aggressive, 6 s / 1 s; wav2vec2-ja aligner by default | TEN, group text cleanup, model and alignment binding with fallback distinctions. |
| Cohere-CrispASR | Cohere Transcribe models, FireRed Balanced, 3 s / 300 ms; wav2vec2-ja aligner by default | Model/decoder and transcript policy, text cleanup before alignment, native aligner and device validation. |
| MOSS-CrispASR | MOSS Transcribe Diarize, FireRed Balanced, up to 240 s / 5 s; uses segment timing and MOSS-specific cleanup | Long-context memory/thermal verification; semantic scenes, model decoder/stops, segment timing and specialized cleanup. |

Upstream GUI Transcription Mode defaults to **Balanced with Aggressive sensitivity**. Its Anime placeholder there is disabled; actual Anime-Whisper is an Ensemble choice (or CLI generator). Ensemble starts on **Cohere-CrispASR / Balanced / Semantic / FireRedVAD** for pass 1 and **Parakeet-CrispASR / Aggressive / Semantic / TEN** for pass 2. Pass 2 is disabled until selected. The GUI's named Ensemble presets are user-saved configuration JSON, not another built-in list.

Desktop merge strategies are `pass1_primary`, `pass2_primary`, `pass1_overlap`, `pass2_overlap`, `smart_merge`, `longest`, and `full_merge`. Full Ensemble support requires two actual runnable passes, matching overlap and de-duplication logic, resource isolation, progress/cancellation and failure recovery. A single native run or two different Whisper weights is not the upstream default Ensemble.

### Upstream source pointers

- [GUI mode lists and default state](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/webview_gui/assets)
- [CLI dispatch and mode flags](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/main.py)
- [CrispASR pass setting resolver](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/crispasr/pass_settings.py) and [pinned model manifest](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/crispasr/manifest.py)
- [CrispASR and classic pipeline rows](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/pipelines) and [Ensemble source](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/ensemble)

## Anime-Whisper experimental mobile preview

This preview uses the real [litagin Anime-Whisper model](https://huggingface.co/litagin/anime-whisper), from the [pinned MIT-licensed Aratako GGML conversion](https://huggingface.co/Aratako/anime-whisper-ggml/tree/35b467f144c62a3ab2d84bfbb517d6af5135444a), not a relabeled Turbo/Kotoba model. The converter cautions that the model may emit stray leading text. Studio Subtitle uses FireRed (not the desktop Anime-Whisper WhisperSeg/TEN choices) and one subtitle per VAD speech group, with no forced aligner. Device inference and desktop comparison are pending. Two-pass now runs any two implemented Android routes sequentially using the upstream cue merge strategies, not the full upstream preset menu.
