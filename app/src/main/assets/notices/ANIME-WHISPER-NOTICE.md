# Anime-Whisper model provenance

- [Original Anime-Whisper, litagin](https://huggingface.co/litagin/anime-whisper), model card declares MIT.
- [Pinned GGML conversion, Aratako](https://huggingface.co/Aratako/anime-whisper-ggml/tree/35b467f144c62a3ab2d84bfbb517d6af5135444a), model card declares MIT; conversion notes warn of occasional unexpected output.
- The app downloads the Q5_0 file only when requested, and verifies exact size and SHA-256. No model bytes ship in the app or source tree.
