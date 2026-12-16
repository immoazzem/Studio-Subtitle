# Studio Subtitle

An Android-first port in progress of the original [WhisperJAV](https://github.com/meizhong986/WhisperJAV/tree/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c) subtitle workflow. The initial target is a Galaxy S24 Ultra and Japanese transcription. This milestone is not yet equivalent to desktop WhisperJAV.

## Build an APK using GitHub Actions

For updates that preserve app data, use the [stable signing workflow](docs/stable-apk-signing.md). Debug QA APKs are for testing and may use a different signing key on every run.

1. Place the contents of this directory at the root of a new GitHub repository. The repository can be private.
2. Go to **Actions → Build debug QA APK → Run workflow** and select your branch. Your repository may require enabling Actions first.
3. Wait until the build is green. The run's **Artifacts** section contains **Studio-Subtitle-debug-QA-arm64**. Unzip it and install the APK on the S24 Ultra. You may need to let the browser or file manager install apps from that source. This is a debug APK, not a Play release; an APK signed with a different key can't update a previous installation.

The app downloads models separately: choose a transcription preset, then tap **Download models** (the initial Turbo Q8 + FireRed pair is roughly 877 MB). Android’s download service owns the transfer, shows progress, and retries supported interruptions independently of the app screen. When you reopen the app it reconnects to queued transfers and verifies size and SHA-256 before marking them ready. You can switch to airplane mode after installing the models and use locally accessible media.

## Use the app

- **Video → Subtitles:** Pick a video and audio track, then tap **Transcribe**. After a successful extraction, a completed, app-private mono 16 kHz WAV can be reused when reopening the job. A crash during extraction restarts extraction; a crash during recognition restarts recognition from the saved WAV.
- **Extract Audio → Save audio:** Save a separate normalized WAV through Android's file picker. The original file is not modified. **Clear cached audio** removes only app-private copies, not your audio exports or subtitle edits.
- **Audio → Subtitles:** Pick WAV or another Android-supported audio file and go through the same subtitle workflow, without opening the original video.
- **Four-tab workspace:** Studio opens/imports projects; Pipeline configures real Android models and saved presets; Queue processes selected files in order; Export saves or shares subtitles and recovered audio. The editor follows the original caption prototype, while the workspace follows the supplied screenshots.
- **Batch queue:** Pick multiple video or audio files, download the selected models, then run one file at a time using its first supported audio track. Jobs persist locally. Pause after the active file or stop now; interrupted jobs can be retried. Existing subtitle projects are kept rather than overwritten.
- **Live job workspace:** Shows separate audio extraction, speech detection, model loading, recognition and subtitle stages. Percentages use observed bytes, audio timestamps or completed recognition groups; stages without measurements remain indeterminate. A real stage console and CPU/GPU/RAM/battery panel help diagnose long jobs. A foreground job notification shows progress after pressing Home when notifications are allowed; it does not promise survival after force-stop.
- **Performance and diagnostics:** Debug-signed Android APKs compile the native engine with optimization. Recognition shows the current chunk and only reports percentages backed by measured work; a long first chunk stays indeterminate instead of sitting at 0%. Copy debug log reports model, clip duration, phases and elapsed times, without source names or subtitle text. The speed difference still needs real handset testing.
- **ChronosJAV Android preview:** Choose Anime-Whisper Q5 or Qwen3-ASR 1.7B Q4_K in Pipeline. These are real offline text-generation routes with FireRed speech-group timings, not the complete desktop mode. See [support and differences](docs/chronosjav-android.md).
- **Appearance:** Four persistent app themes (Noir, Emerald, Violet, Amber) are independent of the four editor caption styles.
- **Model backups:** In **Pipeline → Model backups**, save one model or all installed models to a folder you control. Choose a local subfolder such as **Downloads → Studio Models**, not the Android app's own storage. After reinstalling, use **Restore model files** and select the backups. Studio verifies their size and SHA-256 before installing them. This does not copy projects, captions, or media.
- **Offline English subtitles:** From Studio Script or Export, save the Japanese SRT or translate the current cues into English. The optional model runs on-device without repeating transcription. The same project keeps both tracks; English is marked as an earlier revision after Japanese edits. [How it works](docs/offline-english.md).
- **Raw Japanese:** In Export & Delivery, save the first pass as a separate Japanese SRT before text cleanup, ensemble merging or edits. Older projects need a new transcription to capture raw output.
- **Editor:** Preview and scrub real media in the prototype’s compact editor, with a persistent canvas and waveform above independently scrolling Script, Style and Animate panels. Use four visual presets, caption positioning, safe zones, cue splitting, merging and undo/redo. Save or share SRT, WebVTT and ASS through Android’s native file picker and share sheet, without broad storage access. Styling is written to ASS where supported; burn-in and word-level karaoke are not implemented. For audio preview, Android needs access to the original source; the exported WAV is separate.
- **Stats:** App CPU (100% is one core), app RAM, available phone RAM, battery/charging, and Android thermal status. It doesn't need a permission to draw over other apps.

## Local build

The checked-in wrapper uses Gradle 8.11.1, JDK 17 and Android SDK 35. Install Android build-tools 35.0.0, NDK 27.2.12479018 and CMake 3.22.1; put the SDK path in ANDROID_HOME or local.properties.

    bash scripts/prepare-crispasr.sh
    bash scripts/prepare-llama.sh
    ./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug

The normal APK builds pinned CrispASR (speech) and llama.cpp (local translation) as separate native libraries; never share an APK built with the local-only skipNative switch. No model files are committed. GitHub Actions does not require Android Studio and does not need a model to package the app.

## What is ported now

The Android picker has Turbo, Large and Kotoba recipes, eight pinned Whisper weight variants, an experimental ninth model using the actual Anime-Whisper weights converted to GGML, and Conservative, Balanced and Aggressive FireRed sensitivity. These use pinned CrispASR, bounded 16 kHz windows, timestamped Japanese cue assembly and conservative cleanup. Fixed analysis windows are a substitute for desktop semantic scene clustering, not a claim of parity. The selected backend/build, cue cleanup and streaming resampling need comparison against the desktop recipe on identical files and weights before relying on equivalent output. Two-pass mode runs two selectable Android models sequentially, with all seven upstream cue merge strategies and named settings presets. The desktop default Cohere/Parakeet pairing is not available. Anime and Qwen-based ChronosJAV use FireRed speech grouping with optional Japanese cue-start alignment. Android does not have the classic desktop modes, all other GGUF engines, burn-in, word-level karaoke, or GPU inference. [Full upstream inventory](docs/whisperjav-parity.md) and [Android differences](docs/native-preset-parity.md).

See [device acceptance checklist](docs/device-acceptance.md). [Original WhisperJAV license](docs/WHISPERJAV-LICENSE), [third-party notices](docs/WHISPERJAV-NOTICES), and [CrispASR license](docs/CRISPASR-LICENSE) are included. Model weights are downloaded from their original pinned repositories; obey their separate terms.
