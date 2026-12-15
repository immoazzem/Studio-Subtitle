package com.studiosubtitle

/** This is a text generator and is never part of the required speech-model set. */
internal object StudioTranslationModel {
    val label = "Hy-MT2 1.8B"
    val file = StudioModels.Model(
        "Hy-MT2-1.8B-Q4_K_M.gguf",
        "https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/resolve/6c541cd9ceb0f6ae60efb2c29fb597a498203db1/Hy-MT2-1.8B-Q4_K_M.gguf",
        1133080448,
        "dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699",
    )
}
