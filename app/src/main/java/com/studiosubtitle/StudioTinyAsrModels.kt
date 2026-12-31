package com.studiosubtitle

/**
 * Independent Telegram TinyASR Japanese INT4 Zipformer and its own Silero VAD.
 *
 * HF source: TelegramMessenger/TinyASR at 0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239.
 * Both compressed pins match the official LFS metadata and actual upstream files.
 * TinyASR code/ASR weights are Apache-2.0; Silero VAD is MIT.
 * Only the verified compressed originals are persistent/downloadable/backup assets.
 * The native loader requires uncompressed TZF and ONNX in private transient storage.
 */
internal object StudioTinyAsrModels {
    private const val base = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
    val japanese = StudioModels.Model("ja.tzf.gz", base + "ja.tzf.gz", 38_764_152L,
        "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7")
    val vad = StudioModels.Model("silero_vad.onnx.gz", base + "silero_vad.onnx.gz", 1_936_861L,
        "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13")

    const val japaneseRawBytes = 43_302_166L
    const val japaneseRawSha = "a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8"
    const val vadRawBytes = 2_204_103L
    const val vadRawSha = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"
}
