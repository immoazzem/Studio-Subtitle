# Studio Subtitle: WhisperJAV parity inventory

**Reference:** [WhisperJAV v1.10.4 source at `18d29a5`](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c). **Android 0.1.3 source:** Whisper Turbo, Whisper Large, Kotoba-CrispASR, and an experimental GGML Anime-Whisper route with FireRed speech-group timing; nine weights and three sensitivity settings. The app can run two of these supported passes, use all seven upstream cue merge strategies, and store named presets. This is not the desktop default pairing or full ChronosJAV parity. Android is not desktop parity, and an entry in this inventory does not mean Android can run it. The newer [ChronosJAV Android preview](chronosjav-android.md) adds native Anime-Whisper and Qwen3-ASR with FireRed VAD-only framing, and optional wav2vec2-ja cue-start alignment. The [optional WhisperSeg detector](whisperseg-android.md) is now ported with fixed windows by default or optional [Semantic scenes](chronosjav-android.md#optional-semantic-scenes) in its ChronosJAV presets; TEN and alternate desktop timing/model paths are not yet ported. Do not expose unavailable choices as working; enable individual modes only after matching their reference behavior and testing on an S24 Ultra.

## Modes and desktop model menus

Listed models here are the upstream GUI choices for each pipeline, not shorthand for every compatible checkpoint. The CLI accepts strings for classic model overrides and Hugging Face IDs; model/provider compatibility remains a runtime constraint. CrispASR IDs below are a strict allow-list.

| Mode / pipeline | Provider and behavior | Supported desktop GUI model choices |
|---|---|---|
| Balanced | Faster-Whisper/CT2; own Silero VAD, selectable 3.1/4.0/6.2 (default 4.0); no external VAD or VAD-only enhancement | `large-v2`, `large-v3`, `TransWithAI/whisper-ja-1.5B-ct2` |
| Fidelity | OpenAI Whisper, scene detection and FireRedVAD by default | `large-v2`, `large-v3`, `turbo` |
| Fast | Stable-TS (CT2 path), scene detection; legacy preset no separate VAD | `large-v2`, `large-v3` |
| Faster | Stable-TS (CT2 path), whole audio; no default scene detection or separate VAD | `large-v2`, `large-v3` |
| Transformers | Hugging Face, defaults to its own chunking and to segment timestamps/15 s chunks in CLI | `kotoba-tech/kotoba-whisper-bilingual-v1.0` (default), `kotoba-tech/kotoba-whisper-v2.2`, `kotoba-tech/kotoba-whisper-v2.1`, `kotoba-tech/kotoba-whisper-v2.0`, `openai/whisper-large-v3-turbo`, `openai/whisper-large-v2` |
| ChronosJAV / Qwen3-ASR | `--mode qwen` or Ensemble pass `qwen`; speech groups supply cue timing by default, optional forced alignment and timing model | `Qwen/Qwen3-ASR-1.7B` (default), `Qwen/Qwen3-ASR-0.6B`, `jaykwok/Qwen3-ASR-1.7B-JA-Anime-Galgame`, `neosophie/Qwen3-ASR-1.7B-JA` |
| ChronosJAV / Anime-Whisper | Second ChronosJAV generator, not a separate CLI mode; `--mode qwen --qwen-generator anime-whisper` or separate Ensemble GUI row | `litagin/anime-whisper` (default), `efwkjn/whisper-ja-anime-v0.3` (experimental), `kotoba-tech/kotoba-whisper-v2.0`, `kotoba-tech/kotoba-whisper-v2.1` |
| BYOP Faster Whisper XXL | Ensemble slot 1 or 2; external desktop executable, not a native Android backend | `large-v2` (default), `large-v3`, `large-v3-turbo`, `medium` |
| Decoupled | CLI-only `--pipeline decoupled` / custom YAML via `--pipeline-config`; overrides `--mode`; experimental modular workflow | Configured generator and engine supplied by YAML, not a separate model menu |

The direct GUI Transcription tab presents the five classic/Transformers entries, plus an explicitly disabled “anime” placeholder. Its generic Advanced model dropdown lists `large-v2`, `large-v3`, `turbo`; this is not the same as the Ensemble compatibility picker. Its Faster label advertises “turbo-int8-batch8”, whereas the source's Ensemble compatibility map offers only `large-v2` and `large-v3` for Faster, and the Stable-TS registry declares `large-v2`. Do not use that label alone to add a model option. Upstream classic `--mode` defaults to Balanced; single-pass CLI strictly lists `fidelity, balanced, fast, faster, transformers, qwen`. The dormant Cohere generator in ChronosJAV is not runnable through the supported generator selector; do not confuse it with Cohere-CrispASR.

Sources: [CLI and dispatch](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/main.py), [GUI model compatibility/menus](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/webview_gui/assets/app.js), [GUI markup](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/webview_gui/assets/index.html), [legacy definitions](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/legacy.py), [README mode overview](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/README.md#processing-modes).

## All nine CrispASR pipelines (desktop Ensemble only, Japanese only)

**Bold** = registry default; timing describes default behavior, not all options. These are per-pipeline models, not a universal selectable list.

| Desktop pipeline | Default detector / sensitivity / timing | Exact `--passN-model` choices |
|---|---|---|
| `parakeet-crispasr` | TEN / Aggressive / model timing | **`parakeet-tdt-0.6b-ja`**, `parakeet-tdt-0.6b-ja-f16` |
| `cohere-crispasr` | FireRed / Balanced / wav2vec2-ja aligner | **`cohere-asr-ja-v0.1`**, `cohere-asr-ja-v0.1-f16`, `cohere-asr-ja`, `cohere-asr-ja-f16`, `cohere-transcribe-2`, `cohere-transcribe-2-f16`, `cohere-transcribe-2-nano`, `cohere-transcribe-2-nano-f16` |
| `reazonspeech-crispasr` | TEN / Aggressive / model timing | **`reazonspeech-nemo-v2-f16`**, `reazonspeech-nemo-v2-q8_0` |
| `kotoba-crispasr` | FireRed / Balanced / model timing | **`kotoba-whisper-v2.0-f16`**, `kotoba-whisper-v2.0-q5_0` |
| `whisper-turbo-crispasr` | FireRed / Balanced / model timing | **`whisper-large-v3-turbo-f16`**, `whisper-large-v3-turbo-q8_0` |
| `whisper-large-crispasr` | FireRed / Balanced / model timing | **`whisper-large-v2-f16`**, `whisper-large-v2-q8_0`, `whisper-large-v3-f16`, `whisper-large-v3-q5_0` |
| `moss-crispasr` | FireRed / Balanced / model timing, 90–240 s semantic scenes and up to 240 s VAD groups | **`moss-transcribe-diarize-0.9b-f16`**, `moss-transcribe-diarize-0.9b-q8_0` |
| `haas-crispasr` | TEN / Aggressive / model timing | **`haas-ja-v1.0-f16`**, `haas-ja-v1.0-q8_0` |
| `qwen3-asr-crispasr` | TEN / Aggressive / wav2vec2-ja aligner | **`qwen3-asr-1.7b-f16`**, `qwen3-asr-1.7b-ja-anime-q8_0` |

The default scene detector is Semantic (typically 12–48 s for CrispASR except MOSS). Turbo's upstream FireRed groups cap at 3 s, use a 0.3 s gap and 100 ms start/end padding, and cues break on sentence ends with model-derived times. The manifest includes hashes, sizes, repositories, exact revisions, licenses, and the two Turbo weight options; if Android uses quantized weights, compare desktop against the same quantized weights before claiming parity.

Sources: [strict manifest](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/crispasr/manifest.py), [CrispASR settings](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/crispasr/pass_settings.py), [Turbo rule](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/pipelines/whisper_turbo_crispasr_pipeline.py).

## Presets, defaults and pass combinations

- **Sensitivity presets:** Conservative, Balanced and Aggressive. Conservative favors fewer false positives; Aggressive favors quiet speech recall; Balanced is the middle. They are resolved per backend, not one universal numeric threshold or three additional ASR modes. For example, FireRed base YAML uses thresholds `0.50 / 0.40 / 0.30` and minimum speech/silence `250 / 200 / 150 ms` for Conservative/Balanced/Aggressive; TEN base YAML uses `0.42 / 0.32 / 0.22` and `200 / 150 / 100 ms`. A pipeline may then impose its own max grouping, padding, or timing; user overrides can also apply. Single-pass CLI and initial GUI Transcription sensitivity default to Aggressive. Ordinary Ensemble passes default to Balanced unless a pipeline/pass-specific default applies.
- **Current Ensemble GUI starting state:** pass 1 Cohere-CrispASR / Balanced / Semantic / no enhancer / FireRedVAD; pass 2 Parakeet-CrispASR / Aggressive / Semantic / no enhancer / TEN VAD, **disabled** until enabled. Defaults: serial per-file (“Finish each file”) and `pass1_primary`. The CLI's pass 1 default is instead `balanced`, and pass 2 is absent until requested. README's v1.9.5 Qwen+anime pairing is historical/example, not the current default GUI.
- **ChronosJAV when explicitly selected in Ensemble:** Qwen on pass 1 defaults FireRed/Aggressive; Qwen on pass 2 TEN/Balanced; Anime-Whisper on pass 2 TEN/Aggressive. Anime-Whisper pass 1 has no special rule in the CLI table (ordinary Balanced; worker uses WhisperSeg when no override is specified). The default ChronosJAV timing is `vad_only` with no timing model; naming an aligner without a timing mode selects `aligner_vad_fallback`, and an explicit mode wins.
- **Named pass presets** are user-saved JSON snapshots of a pass configuration (pipeline, sensitivity, model, etc.), not bundled additional modes. Desktop scene choices include Semantic, Auditok, Silero, and None where the pipeline accepts them. R-SCN is dormant/not offered. Desktop enhancement controls include None, FFmpeg DSP, ZipEnhancer, HTDemucs, Mel-Band-RoFormer and Mini-BS-RoFormer, with VAD-only handling where supported. Enthusiast options should follow the exact pipeline compatibility rules rather than copying all controls to every mode.
- **Ensemble merge choices:** `pass1_primary`, `pass2_primary`, `pass1_overlap`, `pass2_overlap`, `smart_merge`, `full_merge`, `longest`. Port individually and validate overlap handling before claiming equivalence.

Sources: [pass sensitivity defaults](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/segmenter_presets.py), [Chronos timing](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/chronosjav_timing.py), [saved presets](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/settings/presets.py), [FireRed preset YAML](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/v4/ecosystems/tools/firered-vad-speech-segmentation.yaml), [TEN preset YAML](https://github.com/meizhong986/WhisperJAV/blob/18d29a5/whisperjav/config/v4/ecosystems/tools/ten-speech-segmentation.yaml).
