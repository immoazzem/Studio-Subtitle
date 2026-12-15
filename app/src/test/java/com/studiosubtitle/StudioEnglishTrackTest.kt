package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioEnglishTrackTest {
    @Test fun usesSavedJapaneseTimeAndTextAsTheRevision() {
        val japanese = listOf(Cue(523, 1390, "ただいま。"), Cue(1601, 2650, "お帰りなさい。"))
        val english = japanese.zip(listOf("I'm home.", "Welcome home.")) { cue, translated -> cue.copy(text = translated) }
        val track = StudioEnglishTrack(studioCueFingerprint(japanese), "test", 2, english)
        assertTrue(track.matches(japanese.map { it.copy() }))
        assertFalse(track.matches(japanese.map { it.copy(text = it.text + "！") }))
        assertFalse(track.matches(japanese.map { it.copy(startMs = it.startMs + 1) }))
        assertEquals(japanese.map { it.startMs to it.endMs }, track.cues.map { it.startMs to it.endMs })
        assertTrue(Subtitle.srt(track.cues).contains("00:00:00,523 --> 00:00:01,390"))
        assertEquals("ただいま。", japanese.first().text)
    }

    @Test fun aTranslationModelIsNotNeededForJapaneseTranscription() {
        assertTrue(StudioPreset.allFiles.none { it.name == StudioTranslationModel.file.name })
        assertTrue(StudioPreset.entries.all { p -> p.required.none { it.name == StudioTranslationModel.file.name } })
    }
}
