package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class StudioLiveTranscriptTest {
    @Test fun keepsNewestEightWithTotalCountAndOriginalJapanese() {
        val before = StudioLiveTranscript("session")
        val first = (0L..4L).map { Cue(it * 100, it * 100 + 89, "台詞$it") }
        val second = (5L..11L).map { Cue(it * 100, it * 100 + 89, "台詞$it") }
        val after = before.append(first).append(second)
        assertEquals(0, before.total)
        assertEquals(12, after.total)
        assertEquals((first + second).takeLast(8), after.recent)
        assertEquals("台詞11", after.recent.last().text)
    }

    @Test fun ignoresBlankAndInvalidIntervals() {
        val before = StudioLiveTranscript("session")
        val after = before.append(listOf(Cue(200, 200, "音"), Cue(100, 200, " ")))
        assertSame(before, after)
    }

    @Test fun optionalJapaneseAlignmentUsesRecognitionStage() {
        assertEquals(1, studioProgressStep("Aligning Japanese subtitles · Cue 1/2", download = false, extractOnly = false))
    }
}
