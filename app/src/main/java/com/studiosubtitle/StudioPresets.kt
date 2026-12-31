package com.studiosubtitle

/** Only entries with a real Android inference and timing route are selectable. */
enum class StudioPreset(
    val label: String,
    val format: String,
    val recipe: NativeRecipe,
    val model: StudioModels.Model,
    val usesWhisperSeg: Boolean = false,
) {
    TurboQ8("Whisper Turbo", "Q8", NativeRecipe.WhisperTurbo, StudioModels.speech),
    TurboF16("Whisper Turbo", "F16 · desktop default", NativeRecipe.WhisperTurbo, whisper(
        "ggml-large-v3-turbo.bin", 1624555275, "1fc70f774d38eb169993ac391eea357ef47c88757ef72ee5943879b7e8e2bc69")),
    LargeV2Q8("Whisper Large v2", "Q8", NativeRecipe.WhisperLarge, whisper(
        "ggml-large-v2-q8_0.bin", 1656129691, "fef54e6d898246a65c8285bfa83bd1807e27fadf54d5d4e81754c47634737e8c")),
    LargeV2F16("Whisper Large v2", "F16 · desktop default for Large", NativeRecipe.WhisperLarge, whisper(
        "ggml-large-v2.bin", 3094623691, "9a423fe4d40c82774b6af34115b8b935f34152246eb19e80e376071d3f999487")),
    LargeV3Q5("Whisper Large v3", "Q5", NativeRecipe.WhisperLarge, whisper(
        "ggml-large-v3-q5_0.bin", 1081140203, "d75795ecff3f83b5faa89d1900604ad8c780abd5739fae406de19f23ecd98ad1")),
    LargeV3F16("Whisper Large v3", "F16", NativeRecipe.WhisperLarge, whisper(
        "ggml-large-v3.bin", 3095033483, "64d182b440b98d5203c4f9bd541544d84c605196c4f7b845dfa11fb23594d1e2")),
    KotobaQ5("Kotoba Whisper v2.0", "Q5", NativeRecipe.Kotoba, kotoba(
        "ggml-kotoba-whisper-v2.0-q5_0.bin", 537819875, "4a3b92192b5d3578ff854a5876213e2e27af0c2d357492c2d14271e82c303658")),
    KotobaF16("Kotoba Whisper v2.0", "F16 · desktop default", NativeRecipe.Kotoba, kotoba(
        "ggml-kotoba-whisper-v2.0.bin", 1519521155, "eff70a8a236e731abba774ba71e1f6d0fce53302137208c32207e694e0bf4546")),
    AnimeQ5("Anime-Whisper", "Q5 · lightweight path", NativeRecipe.AnimeWhisper, animeModel()),
    ChronosAnimeQ5("ChronosJAV · Anime-Whisper", "Q5 · Japanese ASR", NativeRecipe.ChronosAnime, animeModel()),
    ChronosAnimeWhisperSeg("ChronosJAV · Anime-Whisper + WhisperSeg", "Q5 · Japanese ASR", NativeRecipe.ChronosAnime, animeModel(), true),
    ChronosQwenQ4("ChronosJAV · Qwen3-ASR 1.7B", "Q4_K · Japanese ASR", NativeRecipe.ChronosQwen, qwenModel()),
    ChronosQwenWhisperSeg("ChronosJAV · Qwen3-ASR + WhisperSeg", "Q4_K · Japanese ASR", NativeRecipe.ChronosQwen, qwenModel(), true),
    TinyAsrJapanese("TinyASR · Japanese", "INT4 · Zipformer", NativeRecipe.TinyAsrJapanese, StudioTinyAsrModels.japanese);

    val detector: StudioModels.Model get() = when {
        this == TinyAsrJapanese -> StudioTinyAsrModels.vad
        usesWhisperSeg -> StudioModels.whisperSeg
        else -> StudioModels.vad
    }
    val detectorLabel: String get() = when {
        this == TinyAsrJapanese -> "Silero VAD"
        usesWhisperSeg -> "WhisperSeg"
        else -> "FireRedVAD"
    }
    val required: List<StudioModels.Model> get() = listOf(model, detector)
    val sizeMb: Long get() = (model.bytes + 500000L) / 1000000L
    companion object {
        val allFiles: List<StudioModels.Model> get() = (entries.map { it.model } + entries.map { it.detector } + listOf(StudioModels.japaneseAligner, StudioModels.whisperTimer)).distinctBy { it.name }
    }
}

private fun whisper(name: String, bytes: Long, sha: String) = StudioModels.Model(
    name, "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/" + name, bytes, sha
)

private fun kotoba(name: String, bytes: Long, sha: String) = StudioModels.Model(
    name, "https://huggingface.co/kotoba-tech/kotoba-whisper-v2.0-ggml/resolve/e3a0cf6a62b95911703cfb97d819292e058f12c3/" + name, bytes, sha
)

private fun qwenModel() = StudioModels.Model(
    "qwen3-asr-1.7b-q4_k.gguf",
    "https://huggingface.co/cstr/qwen3-asr-1.7b-GGUF/resolve/e03b1343bb603f92efe9318381465c080634f4f6/qwen3-asr-1.7b-q4_k.gguf",
    1607208832, "c63ddb13133829495c8317f5135b2b3a81dd5e4c5f9e3691f5e18c1b87ed8626")

private fun animeModel() = StudioModels.Model(
    "ggml-anime-whisper-q5_0.bin",
    "https://huggingface.co/Aratako/anime-whisper-ggml/resolve/35b467f144c62a3ab2d84bfbb517d6af5135444a/ggml-anime-whisper-q5_0.bin",
    537819875, "d5b6111bc84107bc641413516a9af083820014ea175ae3a42be05499b86d155c"
)

/** The optional timing model never becomes a dependency of classic or default VAD-only recipes. */
internal fun chronosTimingModel(preset: StudioPreset, enabled: Boolean): StudioModels.Model? =
    StudioModels.japaneseAligner.takeIf { enabled && preset.recipe.isChronos }

internal fun chronosWhisperTimingModel(preset: StudioPreset, enabled: Boolean): StudioModels.Model? =
    StudioModels.whisperTimer.takeIf { enabled && preset.recipe.isChronos }
