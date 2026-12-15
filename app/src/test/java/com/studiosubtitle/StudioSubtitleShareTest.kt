package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class StudioSubtitleShareTest {
    @Test fun preservesJapaneseAndUsesChosenSidecarExtension() {
        assertEquals("日本語 V1.srt", subtitleShareName("日本語 V1.mp4", "srt"))
        assertEquals("日本語.ass", subtitleShareName("日本語.vtt", "ass"))
        assertEquals("Project 1.2.vtt", subtitleShareName("Project 1.2", "vtt"))
    }
    @Test fun rejectsTraversalFormatAndSanitizesControlAndPathCharacters() {
        val name = subtitleShareName("../フォルダ/clip\\bad\n\u202E\u0000.mp4", "vtt")
        assertFalse(name.any { it == '/' || it == '\\' || it.isISOControl() || it == '\u202E' })
        assertFalse(name.startsWith('.'))
        assertThrows(IllegalArgumentException::class.java) { subtitleShareName("title", "../mp4") }
        assertEquals("Studio Subtitle.ass", subtitleShareName("\\../", "ass"))
    }
    @Test fun unicodeFileStemFitsTypicalFilesystemByteLimit() {
        val name = subtitleShareName("𠮷".repeat(200), "srt")
        assertEquals(56, name.removeSuffix(".srt").codePointCount(0, name.removeSuffix(".srt").length))
        assertFalse(name.toByteArray(Charsets.UTF_8).size > 255)
    }
}
