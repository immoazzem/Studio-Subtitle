package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SubtitleTest {
    @Test fun exportsJapaneseAndAbsoluteTiming() {
        val prior = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar"))
            val result = Subtitle.srt(listOf(Cue(3_605_100, 3_607_130, "またね"), Cue(250, 1200, "おはよう"), Cue(-3, 7, "bad")))
            assertEquals("1\n00:00:00,250 --> 00:00:01,200\nおはよう\n\n2\n01:00:05,100 --> 01:00:07,130\nまたね\n", result)
            assertFalse(result.contains("bad"))
        } finally { Locale.setDefault(prior) }
    }
    @Test fun writesValidMultilineCue() {
        assertTrue(Subtitle.srt(listOf(Cue(0, 2000, "一行\r\n\r\n二行"))).contains("一行\n二行"))
    }
}
