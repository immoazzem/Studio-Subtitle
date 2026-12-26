# Offline Japanese-to-English subtitles

1. Open a project with completed or edited Japanese cues, or choose **Studio → Import SRT** to open a subtitle-only project.
2. In **Studio → Script** or **Export**, tap **Translate to English**. On first use, confirm the optional model download and tap Translate once it is ready. Translation settings support zero, two, or four preceding Japanese cues as context.
3. View or save English SRT separately. The project keeps Japanese, raw first-pass Japanese when available, and the new English track.

The translator only receives the current Japanese line and bounded prior context.
It does not reopen media or run speech recognition. Studio assigns the English
reply to the original cue and preserves its start and end time exactly. A
validated track is saved atomically after all cues finish. A cancellation or
error keeps any prior English track. Japanese text/timing edits mark the English
as an earlier revision. Validation protects cue structure, not the meaning of
every translation. Review the English captions before distributing them.

[llama.cpp at the pinned revision](https://github.com/ggml-org/llama.cpp/tree/08c00f2becc85024ef5cb4d705e402bf9a65b0a0)
(MIT) is built separately from CrispASR with its internal symbols isolated.
The ARM64 library is bundled; model weights are not. The text model is
[Hy-MT2 1.8B Q4_K_M at the pinned revision](https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/tree/6c541cd9ceb0f6ae60efb2c29fb597a498203db1)
(Apache-2.0, 1,133,080,448 bytes). Tiny Qwen candidates were not enabled:
they sometimes echoed Japanese or reversed meaning in simple test lines.

For standalone import, use a SubRip SRT up to 4 MiB with UTF-8 or BOM-marked UTF-16.
Studio copies the cues into a local project without retaining access to the source file.
Imported cue text can be edited without changing its timing. For imported tracks, SRT export preserves the saved cue
identifiers, file order and millisecond boundaries; the input file is never rewritten. Plain Japanese SRT is supported for translation;
styled text may need to be exported as plain SRT first.

This ports the local post-transcription and standalone-SRT workflows, not the desktop Ollama
service, cloud providers, or the full model/style matrix. Project tracks
are local to the installation; SRT exports are independent files.

If an installed translator fails its checksum, Studio keeps both subtitle tracks and asks before replacing the model. A temporary read failure can be retried locally. [Installed model integrity, repair, and Android verification](QA-TRANSLATION-MODEL-READINESS.md).

## Verification

On Linux CPU, the exact model and production Kotlin/JNI pipeline translated a
six-cue Japanese fixture in about 16.5 seconds, preserving every millisecond
boundary. Checks included negation, a meeting time, an apology, a countdown,
and a place name. A broader eight-cue comparison still exposed nuance errors.
The Linux result does not measure Galaxy S24 Ultra speed, battery use, or
long-film translation quality.

### Android: genuine pinned model, no network during inference

On **Android API 35 x86_64**, the ordinary **Translate to English** button generated and saved English using the actual Tencent Hy-MT2 1.8B Q4_K_M weights, the production Kotlin pipeline, and its verified-file-descriptor llama.cpp bridge. This is a test on a hardware-accelerated emulator, not an ARM64/S24 handset or a released APK.

- [Cumulative tested source `61dcb00c`](https://github.com/immoazzem/Studio-Subtitle/commit/61dcb00c73cb342edd9f6de6b607d9006cca5555) · [public CI 51949509150 / job 160618036332](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51949509150/job/160618036332). **5/5 Android scenarios** had positive execution markers; **336 host tests passed, one skipped**, zero failures/errors; debug lint and debug app/test APK builds passed. The translator was built from the app's pinned native source with baseline x86_64 CPU instructions. No test translator, substituted catalog, or speech model supplied output.
- **User-facing flow driven by the Android test:** imported a neutral SRT through Android Files; declined a missing-model download; then used **Pipeline → Model backups → Restore model files**. The same picker rejected a 194-byte non-model before any weight transfer. After capacity checks, the runner performed **one bounded official-model download** (1,133,080,448 bytes) and checked the production SHA-256. The valid backup was placed in the emulator's Downloads folder. The app selected it through Android Files and verified it before installing it in its normal model directory. **Translate** then independently verified the installed file, decoded through its open descriptor, and saved a separate English track. This proves genuine restore and translation, not an end-to-end, 1.13 GB Android DownloadManager fetch.
- **Offline boundary:** the emulator and its adb server ran in a separate Linux network namespace from boot to shutdown. It had only loopback, no IPv4 or IPv6 default route, and nonlocal socket probes were rejected. The connected *host* fetched the model; the app could not call an external translation endpoint. Neither APK nor weights were uploaded as an artifact or saved in a model cache.

The following are the actual saved outputs, not stipulated reference strings:

| Source ID | Milliseconds | Input | Saved English |
| --- | --- | --- | --- |
| `0009` | 2501–4007 | 青い傘を持ってきてください。 | Please bring a blue umbrella. |
| `2` | 1027–3113 | 電車は九時に出発します。 | The train leaves at nine o’clock. |
| `007` | 4301–5299 | Platform 4 | Platform 4 |

The already-English cue passed through unchanged without generation. The source identifiers, nonchronological order, overlapping timings, and original Japanese bytes were unchanged. After a real force-stop and new app process, **View English** displayed the generated track; the ordinary English export callback wrote a separate SRT which parsed to the exact saved rows. The export destination was supplied by the test; this was not a create-document picker test. No source audio was present.

One two-generated-cue run took **21.102 s from tapping Translate to the saved track** (including the 1.13 GB verification and model opening). The app process's lifetime RSS high-water mark was **1,496,104 KiB** (about 1.43 GiB); the Java heap ceiling was **192 MiB**. This is not a model-only memory measure or a phone performance/quality benchmark. Physical S24 inference, battery/thermal cost, long-film quality, and speech-to-text were not tested here.

The [earlier preflight 51948577979 / job 160615065594](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51948577979/job/160615065594) correctly stopped before any model GET: Android denied the shell a write into the app's scoped external folder. The successful test used the public backup picker instead of weakening Android storage permissions.
