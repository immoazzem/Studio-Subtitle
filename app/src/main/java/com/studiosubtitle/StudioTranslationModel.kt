package com.studiosubtitle

/** This is a text generator and is never part of the required speech-model set. */
internal object StudioTranslationModel {
    val label = "Qwen3.5 0.8B"
    val file = StudioModels.Model(
        "Qwen3.5-0.8B-Q4_K_M.gguf",
        "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/6ab461498e2023f6e3c1baea90a8f0fe38ab64d0/Qwen3.5-0.8B-Q4_K_M.gguf",
        532517120,
        "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517",
    )
}
