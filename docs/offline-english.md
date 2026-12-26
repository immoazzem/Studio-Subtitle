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
Imported cue text can be edited without changing its timing. Export writes a standard chronological
SRT; the input file is never rewritten. Plain Japanese SRT is supported for translation;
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
