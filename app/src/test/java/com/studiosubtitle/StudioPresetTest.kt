package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test

class StudioPresetTest {
    @Test fun nativeRoutesUseOnlyTheirOwnPinnedWeights() {
        assertEquals(14, StudioPreset.entries.size)
        assertEquals(7, StudioPreset.entries.map { it.recipe }.toSet().size)
        assertEquals(16, StudioPreset.allFiles.size)
        StudioPreset.entries.forEach { preset ->
            assertTrue(preset.model.name in preset.recipe.modelFiles)
            assertTrue(preset.model.sha.matches(Regex("[a-f0-9]{64}")))
            val expectedDetector = when {
                preset == StudioPreset.TinyAsrJapanese -> StudioTinyAsrModels.vad
                preset.usesWhisperSeg -> StudioModels.whisperSeg
                else -> StudioModels.vad
            }
            assertEquals(listOf(preset.model, expectedDetector), preset.required)
        }
        assertEquals("whisper-turbo-q8.bin", StudioPreset.TurboQ8.model.name)
        assertEquals(StudioPreset.AnimeQ5.model, StudioPreset.ChronosAnimeQ5.model)
        assertTrue(StudioPreset.ChronosQwenQ4.recipe.isChronos)
    }
    @Test fun japaneseTimingIsOptInAndOnlyForChronosRecipes() {
        val aligner = StudioModels.japaneseAligner
        assertEquals(231505920L, aligner.bytes)
        assertEquals(1, StudioPreset.allFiles.count { it == aligner })
        assertTrue(aligner.url.contains("/resolve/16c3b21fe7858426806f4bf795578497e0b5dad2/"))
        for (preset in StudioPreset.entries) {
            assertNull(chronosTimingModel(preset, enabled = false))
            assertEquals(if (preset.recipe.isChronos) aligner else null, chronosTimingModel(preset, enabled = true))
            assertTrue(aligner !in preset.required)
        }
    }

    @Test fun whisperTimerIsSeparateOptionalAndPinnedOnlyForChronos() {
        val timer = StudioModels.whisperTimer
        assertEquals("ggml-small.bin", timer.name)
        assertEquals(487601967L, timer.bytes)
        assertTrue(timer.url.endsWith("/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.bin"))
        assertEquals("1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b", timer.sha)
        assertEquals(1, StudioPreset.allFiles.count { it == timer })
        for (preset in StudioPreset.entries) {
            assertNull(chronosWhisperTimingModel(preset, enabled = false))
            assertEquals(if (preset.recipe.isChronos) timer else null, chronosWhisperTimingModel(preset, enabled = true))
            assertTrue(timer !in preset.required)
        }
    }
}
