package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioPresetTest {
    @Test fun nativeRoutesUseOnlyTheirOwnPinnedWeights() {
        assertEquals(11, StudioPreset.entries.size)
        assertEquals(6, StudioPreset.entries.map { it.recipe }.toSet().size)
        assertEquals(11, StudioPreset.allFiles.size)
        StudioPreset.entries.forEach { preset ->
            assertTrue(preset.model.name in preset.recipe.modelFiles)
            assertTrue(preset.model.sha.matches(Regex("[a-f0-9]{64}")))
            assertTrue(preset.required.contains(StudioModels.vad))
        }
        assertEquals("whisper-turbo-q8.bin", StudioPreset.TurboQ8.model.name)
        assertEquals(StudioPreset.AnimeQ5.model, StudioPreset.ChronosAnimeQ5.model)
        assertTrue(StudioPreset.ChronosQwenQ4.recipe.isChronos)
    }
}
