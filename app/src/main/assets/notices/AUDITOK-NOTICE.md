# Auditok scene detector

The tokenizer and audio energy validation are an interval-only Kotlin adaptation of
[Auditok v0.5.2](https://github.com/amsehili/auditok/tree/7adf4bc1ed9afff637b8b8b9b2b24e72a1afa7ac).
Copyright Mohamed El Amine SEHILI. See the accompanying AUDITOK-LICENSE.

The two-pass scene wrapper adapts WhisperJAV v1.10.4 (MIT), pinned at
18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c, for a 16 kHz mono WAV checkpoint.
See the accompanying Whisper timing notice for the WhisperJAV MIT license.
Studio does not bundle Python or add a model for this detector.
