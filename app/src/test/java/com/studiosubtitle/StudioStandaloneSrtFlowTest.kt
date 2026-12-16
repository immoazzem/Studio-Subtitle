package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioStandaloneSrtFlowTest {
    @Test fun importedProjectCanTranslateWithoutMediaAndExportSeparateExactTimings() {
        val original = ("9\r\n00:00:03,037 --> 00:00:05,209\r\n雨ですね。\r\nもう少しここに。\r\n\r\n" +
            "88\r\n00:00:05,200 --> 00:00:08,000\r\n  Already English.  \r\n").toByteArray()
        val snapshot = original.copyOf()
        val japanese = StudioSrtImport.parse(original.inputStream())
        val requests = mutableListOf<StudioTranslation.Request>()
        val english = StudioTranslation.translateCues(studioTranslatableCues(japanese)) {
            requests.add(it)
            "It's raining.\nLet's stay a bit longer.".toByteArray()
        }
        assertArrayEquals(snapshot, original)
        assertEquals(listOf(3037L to 5209L, 5200L to 8000L), japanese.map { it.startMs to it.endMs })
        assertEquals(japanese.map { it.startMs to it.endMs }, english.map { it.startMs to it.endMs })
        assertEquals("雨ですね。\nもう少しここに。", requests.single().source)
        assertEquals(japanese[1], english[1])
        assertEquals(japanese, StudioSrtImport.parse(Subtitle.srt(japanese, preserveRecognizerSpacing = true).toByteArray()))
        assertEquals(english, StudioSrtImport.parse(Subtitle.srt(english, preserveRecognizerSpacing = true).toByteArray()))
        val translated = StudioEnglishTrack(studioCueFingerprint(japanese), "test-model", 2, english)
        assertTrue(translated.matches(japanese))
        assertFalse(translated.matches(japanese.toMutableList().apply { this[0] = this[0].copy(text = "新しい文。") }))
    }
}
