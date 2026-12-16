package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioSemanticRouteTest {
    @Test fun padsRetainSourcePositionsAndClampAtAudioEdges() {
        val a = StudioSemanticScenes.Scene(0.0, 1.0, 1.0, .05, .35)
        val b = StudioSemanticScenes.Scene(1.0, 2.0, 1.0, .25, .35)
        assertEquals(listOf(SampleSpan(0, 21600), SampleSpan(12000, 32000)),
            StudioSemanticWavRanges.padded(listOf(a, b), 32_000))
    }

    @Test fun stitchDropsNestedCuesAndKeepsEarlierEndTime() {
        val a = Cue(1000, 2300, "前")
        val nested = Cue(1200, 1500, "前")
        val b = Cue(2110, 2940, "後")
        val c = Cue(2940, 3010, "終")
        val result = StudioSemanticCueOverlap.resolve(listOf(b, nested, a, c))
        assertEquals(listOf(a, b.copy(startMs = 2301), c), result.cues)
        assertEquals(1, result.droppedNested)
        assertEquals(1, result.shiftedStarts)
    }

    @Test fun unsupportedLengthStopsBeforeReadingPcm() {
        val err = runCatching {
            StudioSemanticScenes.detect(30L * 60 * 16000,
                { _, _ -> throw AssertionError("Did not preflight point limit") })
        }.exceptionOrNull()
        assertTrue(err is IllegalStateException)
        assertTrue(err?.message.orEmpty().contains("Semantic limit"))
    }

    @Test fun quietShortAudioCoversItsTimeline() {
        val result = StudioSemanticScenes.detect(3200, { _, n -> FloatArray(n) }, minimum = 12.0, maximum = 48.0)
        assertEquals(1, result.size)
        assertEquals(listOf(SampleSpan(0, 3200)), StudioSemanticWavRanges.padded(result, 3200))
    }
}
