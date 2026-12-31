# TinyASR Japanese and Silero VAD

- TinyASR library and Japanese recognition weights: Apache-2.0.
  [Upstream runtime](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84)
  and [official model distribution](https://huggingface.co/TelegramMessenger/TinyASR/tree/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models).
- Voice activity detection: [Silero VAD](https://github.com/snakers4/silero-vad), MIT, copyright (c) 2020-present Silero Team.
- The upstream TinyASR README attributes training primarily to [YODAS v3](https://huggingface.co/datasets/espnet/yodas3) by ESPnet, CC BY 3.0; per-source credits are in its dataset card.

Studio Subtitle adds its own JNI bridge, exact pinned download and private decompression, Android job integration, word-timed cues and subtitle export. TinyASR is independently selectable and does not imply WhisperJAV parity. Model packs are downloaded separately, not bundled in the APK. License texts are included alongside this notice.
