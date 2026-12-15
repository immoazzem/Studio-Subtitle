package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioEditorCuesTest {
    @Test fun timeRoundTripsAcrossHourAndIsLocaleIndependent() {
        assertEquals("27:04:06.123", editorTime(97_446_123))
        assertEquals(97_446_123L, parseEditorTime("27:04:06.123"))
        assertEquals(900L, parseEditorTime("00:00:00,9"))
        assertEquals(0L, parseEditorTime("00:00:00"))
        assertNull(parseEditorTime("00:61:00.010"))
        assertNull(parseEditorTime("00:00:60.000"))
        assertNull(parseEditorTime("00:04:08.1234"))
        assertNull(parseEditorTime("-01:00:00.000"))
    }

    @Test fun japaneseSplitKeepsTextAndOriginalBounds() {
        val original = Cue(100, 1100, "明日会おう")
        val parts = studioSplitCue(original, 700)!!
        assertEquals(listOf(Cue(100, 700, "明日会"), Cue(700, 1100, "おう")), parts)
        assertEquals(original.text, parts.joinToString("") { it.text })
    }

    @Test fun splitPreservesSupplementaryCharacters() {
        val original = Cue(100, 1100, "晴れ😀雪")
        val parts = studioSplitCue(original, 800)
        assertNotNull(parts)
        assertEquals(original.text, parts!!.joinToString("") { it.text })
        assertTrue(parts.all { it.text.codePoints().noneMatch { cp -> cp in 0xd800..0xdfff } })
    }

    @Test fun cannotSplitOneCharacterOrOneMillisecond() {
        assertNull(studioSplitCue(Cue(1, 10, "猫"), 5))
        assertNull(studioSplitCue(Cue(1, 2, "猫達"), 1))
    }
}
