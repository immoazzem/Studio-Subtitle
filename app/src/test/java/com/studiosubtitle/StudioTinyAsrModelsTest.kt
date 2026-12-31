package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioTinyAsrModelsTest {
    @Test fun officialCompressedAndRawPinsRemainDistinctAndExact() {
        val base = "https://huggingface.co/TelegramMessenger/TinyASR/resolve/0b8ad96c026b90e3d47e20fa2b3d7b0c87a68239/models/"
        assertEquals(StudioModels.Model("ja.tzf.gz", base + "ja.tzf.gz", 38_764_152L,
            "a45ae9ceefd835f445129186d305162ee40a2c7603b2c8bd762e4a51cbb303d7"), StudioTinyAsrModels.japanese)
        assertEquals(StudioModels.Model("silero_vad.onnx.gz", base + "silero_vad.onnx.gz", 1_936_861L,
            "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13"), StudioTinyAsrModels.vad)
        assertEquals(43_302_166L, StudioTinyAsrModels.japaneseRawBytes)
        assertEquals("a26b9d0a81371d26fd8bb53feff6488051496d9843da86a74f5838dc560b6da8", StudioTinyAsrModels.japaneseRawSha)
        assertEquals(2_204_103L, StudioTinyAsrModels.vadRawBytes)
        assertEquals("f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31", StudioTinyAsrModels.vadRawSha)
        assertEquals(40_701_013L, StudioPreset.TinyAsrJapanese.required.sumOf { it.bytes })
    }

    @Test fun independentRouteDoesNotBorrowWhisperResources() {
        val tiny = StudioPreset.TinyAsrJapanese
        assertEquals("TinyASR · Japanese", tiny.label)
        assertEquals("Silero VAD", tiny.detectorLabel)
        assertEquals(NativeRecipe.TinyAsrJapanese, tiny.recipe)
        assertFalse(tiny.recipe.isChronos)
        assertFalse(tiny.usesWhisperSeg)
        assertEquals(listOf(StudioTinyAsrModels.japanese, StudioTinyAsrModels.vad), tiny.required)
        assertNull(chronosTimingModel(tiny, true))
        assertNull(chronosWhisperTimingModel(tiny, true))
        val classicPresets = StudioPreset.entries.filterNot { it == tiny }
        assertEquals(13, classicPresets.size)
        assertEquals(6, classicPresets.map { it.recipe }.toSet().size)
        assertTrue(classicPresets.none { other -> other.required.any { it in tiny.required } })
        assertTrue(StudioPreset.allFiles.containsAll(tiny.required))
    }
}
