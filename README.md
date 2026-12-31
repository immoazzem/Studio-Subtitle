# Studio Subtitle

**Make Japanese subtitles on Android, edit them against the source, and export them without sending your media to a server.**

Studio Subtitle is a native Android port in progress of [WhisperJAV v1.10.4](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c), with the Galaxy S24 Ultra as the first target. It runs transcription and optional English translation on the phone after you download the models. It does not yet reproduce every desktop pipeline.

[Quick start](#quick-start) · [What works today](#what-works-today) · [Install and update](#install-and-update) · [Build from source](#build-from-source)

## Quick start

1. In **Studio**, choose **Video → Subtitles** or **Audio → Subtitles** and open a file. For video, select the audio track you want.
2. In **Pipeline**, start with **Whisper Turbo Q8** and **Balanced** sensitivity. Tap **Download selected models**. Turbo Q8 plus FireRedVAD is about **877 MB**. The app checks each model's size and SHA-256 before use.
3. Tap **Transcribe**. Studio extracts or reuses a 16 kHz mono WAV, detects speech, and then creates Japanese cues. The progress screen distinguishes these stages; some stages have no meaningful percentage.
4. Review the cues in **Studio → Script** and save from **Export**. Choose **Japanese SRT** for the current edited track, or **Raw Japanese SRT** for pass 1 before cleanup, merge, or edits. Re-transcribe older projects if they lack a raw track.
5. For English, use **Translate to English** in Script or Export. Download the optional **Hy-MT2 1.8B Q4_K_M** model (about **1.13 GB**) first. Translation reads the completed Japanese cues, not the original audio. It preserves cue times and saves English alongside Japanese. Review the translation before sharing it.

To keep the extracted audio independently, choose **Extract Audio**. On Android 10+, the finished WAV is saved automatically to **Music → Studio Subtitle** with the source file’s base name. **Delete saved WAV** removes only that exported copy after confirmation; **Save WAV** brings it back from recovery audio. Android 9 uses the manual file picker. Once models are installed, locally accessible media works offline.

## What works today

| Workflow | Android support |
| --- | --- |
| Japanese transcription | Local Whisper Turbo, Whisper Large v2/v3 and Kotoba weights; three FireRed sensitivity levels. Two selectable Android passes can run sequentially with seven merge strategies. |
| TinyASR Japanese | Independent offline INT4 Zipformer with its own Silero VAD: ~41 MB one-time verified compressed download. Select **TinyASR · Japanese** under Pipeline. Full-context file recognition returns timed Japanese words; Studio forms timed subtitle cues, keeps original WAV, supports existing Pause/Stop checkpoints and backs up compressed assets. Branch qualification is recorded separately; no S24 speed/accuracy claim. |
| ChronosJAV | Native **Anime-Whisper Q5** (about **538 MB**) and **Qwen3-ASR 1.7B Q4_K** (about **1.61 GB**) generate Japanese text. Choose FireRedVAD or the optional [original WhisperSeg detector](docs/whisperseg-android.md) (119 MB shared across both recognizers). **VAD-only** timing is the default. Optional **wav2vec2-ja** (232 MB) or **Whisper Small DTW timing** (488 MB) can refine cue starts without changing cue ends or the raw Japanese track. The combined 720 MB preview can also split cues at supported Japanese breaks. |
| Classic CT2 Tiny previews | In an audio/video project without saved cues, use **Try Classic preview** for up to 30 seconds or **Try Classic long preview** for over 30 seconds through 2 minutes. The longer route adds pinned Silero speech detection. Both are opt-in Japanese transcription, not the complete desktop Classic presets, and keep the WAV if timing is incomplete. Confirming may download up to **80 MB** of separate model files; those preview models are not part of the general backup catalog. |
| English subtitles | Offline Hy-MT2 translation with up to four prior Japanese cues as context. This is an Android addition, not the full desktop translation stack. Japanese edits mark older English as out of date. |
| Edit and export | Preview media, adjust cue text and timing, split or merge cues, and undo edits. Export or share **SRT**, **WebVTT**, and **ASS**; ASS supports caption styling where applicable. |
| Queue and diagnostics | Process files sequentially in Queue; see stage progress and a live performance grid: app CPU, active core equivalents and available logical cores, app/system RAM, battery and thermal readings. Device GPU usage is shown only when Android exposes a readable counter. Active jobs can show a foreground notification after pressing Home. Force-stop survival is not guaranteed. |

Already have Japanese subtitles? Choose **Studio → Import SRT**, then **Translate to English**.
It creates a local subtitle-only project, so no audio or video is needed. Cue text can be edited;
Japanese and English export separately. Import does not modify the original file.

The [ChronosJAV support notes](docs/chronosjav-android.md) and [offline translation guide](docs/offline-english.md) describe model choices and tested behavior. For slower jobs, try a short clip with one pass and no optional alignment first.

## Install and update

Studio targets **ARM64 Android 9 or later**. The Galaxy S24 Ultra is the initial target; other phones have not been broadly tested.

- **Development reference:** The [0.1.12-dev ARM64 build artifact](https://github.com/immoazzem/Studio-Subtitle/actions/runs/49675429588/artifacts/16944476262) is the build with model backup and restore. This is a GitHub Actions artifact, not a stable release. Artifacts can expire and may require GitHub sign-in.
- **Stable builds:** Use an owner-signed stable APK when one is published. GitHub QA builds and signing-test artifacts are not substitutes for a stable install. See the [stable APK signing guide](docs/stable-apk-signing.md) for the one-time setup.
- **Before updating:** Do not uninstall just to upgrade. Android normally updates in place when the APK has the same app ID and signing certificate and a higher version code. If the current installation uses a different certificate, Android may reject the update; export anything you need before considering a one-time uninstall. That can delete local projects and cached files.

During transcription or translation, the job strip and Job Details show **Pause**, **Resume**, and **Stop**. Pause and Stop take effect at a safe checkpoint, so a native operation can take time to yield. The queue can also **Pause after this file**. Paused work does not survive a force-stop, and these controls do not manage model downloads.

## Storage and privacy

Source media stays where you picked it. Studio keeps working WAVs and projects in app-managed storage. Subtitle and manual audio exports use Android's file picker. The automatic WAV export for **Extract Audio** uses Android's shared media library and does not require broad storage access. Ordinary video-to-subtitle jobs only keep working audio in recovery storage. **Clear cached audio** removes the working WAV copies, not your exported files or subtitle edits.

In **Pipeline → Model backups**, back up one model or all installed models to a shared folder such as **Downloads → Studio Models**, not the app's own folder. After reinstalling, use **Restore model files**; Studio checks each file before using it. **Model backups do not include projects, subtitle tracks, audio, or media.** Export important tracks separately.

## Build from source

Use **JDK 17**, the included **Gradle 8.11.1** wrapper, **Android SDK 35**, build tools **35.0.0**, NDK **27.2.12479018**, and CMake **3.22.1**. Set `ANDROID_HOME` or add the SDK path to `local.properties`.

```sh
bash scripts/prepare-crispasr.sh
bash scripts/prepare-llama.sh
bash scripts/prepare-classic-ct2.sh
rustup toolchain install 1.91.1 --profile minimal --target aarch64-linux-android
bash scripts/prepare-tinyasr.sh
bash ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

GitHub Actions builds the ARM64 APK without Android Studio or model downloads. Debug APKs are for local development and QA; do not distribute builds made with `-PskipNative`. The speech and translation engines are built as separate native libraries.

## Verification and parity

- **CI:** GitHub Actions built and checked the ARM64 development APK. The [stable signing rehearsal](https://github.com/immoazzem/Studio-Subtitle/actions/runs/49682269280) verified an ARM64 release build using a disposable signing key; it did not publish an owner-signed stable release.
- **Native tests:** Linux tests used the pinned Qwen3-ASR and Japanese alignment weights on real Japanese speech. A separate test translated Japanese cues with the exact Hy-MT2 model and preserved cue timing. These tests are not Galaxy S24 Ultra speed, RAM, or battery benchmarks. Use the [device acceptance checklist](docs/device-acceptance.md) for those checks.
- **Not yet desktop parity:** The Android port uses fixed analysis windows by default. The optional **Semantic scenes** and **Auditok silence scenes** previews work with the two **+ WhisperSeg** ChronosJAV presets. TEN VAD is not yet ported. Desktop default Cohere/Parakeet pairing, classic modes, the full detector/editor and translation model matrix, GPU inference, burn-in, and word-level karaoke are not available on this version. See the [upstream parity inventory](docs/whisperjav-parity.md) and [Android preset differences](docs/native-preset-parity.md).

## Credits and licenses

- [TinyASR](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84) Japanese recognition (Apache-2.0), [official model pack](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models) with Silero VAD (MIT). See the [included notice](app/src/main/assets/notices/TINYASR-NOTICE.md).

Studio Subtitle adapts [WhisperJAV](https://github.com/meizhong986/WhisperJAV) and uses [CrispASR](https://github.com/CrispStrobe/CrispASR) for speech and alignment, and [llama.cpp](https://github.com/ggml-org/llama.cpp) for local text generation. See [WhisperJAV's license](docs/WHISPERJAV-LICENSE), [third-party notices](docs/WHISPERJAV-NOTICES), and [CrispASR's license](docs/CRISPASR-LICENSE). Model weights are not committed or bundled; they are downloaded from pinned repositories and carry their own licenses.
