package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioPresetTest {
    @Test fun nativeRoutesUseOnlyTheirOwnPinnedWeights() {
        assertEquals(9, StudioPreset.entries.size)
        assertEquals(4, StudioPreset.entries.map { it.recipe }.toSet().size)
        assertEquals(10, StudioPreset.allFiles.size)
        StudioPreset.entries.forEach { preset ->
            assertTrue(preset.model.name in preset.recipe.modelFiles)
            assertTrue(preset.model.sha.matches(Regex("[a-f0-9]{64}")))
            assertTrue(preset.required.contains(StudioModels.vad))
        }
        assertEquals("whisper-turbo-q8.bin", StudioPreset.TurboQ8.model.name)
    }
}
