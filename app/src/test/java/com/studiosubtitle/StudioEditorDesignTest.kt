package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioEditorDesignTest {
    @Test fun fourDistinctPrototypePresetDefaults() {
        val styles = StudioLook.entries.map(StudioCaptionStyle::forLook)
        assertEquals(listOf("Creator Pop", "Clean Pill", "Cinema Serif", "Neon Glow"),
            StudioLook.entries.map { it.nameShown })
        assertEquals(listOf(85, 95, 0, 35), styles.map { it.opacity })
        assertEquals(listOf(8, 18, 4, 6), styles.map { it.radius })
        assertEquals("HELLO 日本", styles.first().display("Hello 日本"))
        assertEquals("Hello 日本", styles[1].display("Hello 日本"))
    }

    @Test fun vttKeepsTimeAndEscapesControlCharacters() {
        val cyan = StudioCaptionStyle.forLook(StudioLook.NEON_GLOW)
        val file = studioSidecar(StudioSidecar.VTT, listOf(Cue(250, 1250, "弟 <兄> & 猫")), cyan, .5f, .68f, 1f)
        assertEquals("vtt", file.extension)
        assertEquals("text/vtt", file.mime)
        assertTrue(file.body.startsWith("WEBVTT\n\n"))
        assertTrue(file.body.contains("00:00:00.250 --> 00:00:01.250\n弟 &lt;兄&gt; &amp; 猫"))
    }

    @Test fun assCarriesPositionStyleAndDoesNotInjectControlCodes() {
        val style = StudioCaptionStyle.forLook(StudioLook.CINEMA_SERIF)
        val file = studioSidecar(StudioSidecar.ASS,
            listOf(Cue(1010, 2520, "おはよう\n{\\pos(9,9)}")), style, .5f, .5f, 1f)
        assertEquals("ass", file.extension)
        assertTrue(file.body.contains("PlayResX: 720"))
        assertTrue(file.body.contains("Style: Studio,serif,48"))
        assertTrue(file.body.contains("0:00:01.01,0:00:02.52"))
        assertTrue(file.body.contains("{\\pos(360,360)}おはよう\\N"))
        assertFalse(file.body.contains("{\\pos(9,9)}"))
    }

    @Test fun fillerRemovalIsConservative() {
        assertTrue(studioIsFillerCue(" えっと… "))
        assertTrue(studioIsFillerCue("Um,"))
        assertFalse(studioIsFillerCue("えっと、明日お電話します"))
        assertFalse(studioIsFillerCue("あの方"))
    }
}
