package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WhisperSegTest {
    @Test fun silenceFrontendAndDetectorRemainSilent() {
        val features = WhisperSegFeatures.encode(FloatArray(1200))
        assertEquals(240000, features.size)
        assertTrue(features.all { it == -1.5f })
        val selection = ChronosWhisperSeg.preset(NativeRecipe.ChronosQwen, NativeSensitivity.Balanced)
        assertTrue(WhisperSegDecoder.segments(FloatArray(100) { .09f }, 32000, selection.decoder).isEmpty())
    }

    @Test fun hysteresisKeepsSoftMiddleAndStopsAtConfirmedSilence() {
        val p = FloatArray(80)
        p.fill(.8f, 10, 18)
        p.fill(.18f, 18, 23)
        p.fill(.65f, 23, 30)
        val cfg = WhisperSegDecoder.Settings(.25f, 100, 100, 4000, 100, 100)
        val output = WhisperSegDecoder.segments(p, 24000, cfg)
        assertEquals(listOf(WhisperSegDecoder.Segment(1600, 11200, null)), output)
    }

    @Test fun offlineDecoderPreservesRawOnsetAndCanRefineDisplayStart() {
        val p = FloatArray(100)
        p.fill(.16f, 10, 30)
        p.fill(.80f, 18, 26)
        val sel = ChronosWhisperSeg.preset(NativeRecipe.ChronosAnime, NativeSensitivity.Aggressive)
        val result = WhisperSegDecoder.segments(p, 30000, sel.decoder)
        assertEquals(listOf(WhisperSegDecoder.Segment(3200L, 9920L, 5760L)), result)
        val group = ChronosWhisperSeg.group(result, sel).single()
        assertEquals(3200L, group.audio.start)
        assertEquals(5760L, group.displayStart)
    }

    @Test fun groupDurationAndAudioBoundsArePreserved() {
        val sel = ChronosWhisperSeg.preset(NativeRecipe.ChronosQwen, NativeSensitivity.Balanced)
        val p = FloatArray(280) { .65f }
        val output = WhisperSegDecoder.segments(p, 80000L, sel.decoder)
        assertTrue(output.size >= 2)
        assertTrue(output.zipWithNext().all { (a,b) -> a.end <= b.start })
        assertEquals(80000L, output.last().end)
    }

    @Test fun sameRecognizerWeightsAndSharedOptionalDetector() {
        val a = StudioPreset.ChronosAnimeWhisperSeg
        val q = StudioPreset.ChronosQwenWhisperSeg
        assertEquals(StudioPreset.ChronosAnimeQ5.model, a.model)
        assertEquals(StudioPreset.ChronosQwenQ4.model, q.model)
        assertEquals(StudioModels.whisperSeg, a.detector)
        assertEquals(a.detector, q.detector)
        assertEquals(1, studioBackupCatalog().count { it == a.detector })
    }
}
