package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test
class PairedTrackOrderTest {
    @Test fun translationConsumesSavedOrderAndExactMillisecondBoundaries() {
        val ja=listOf(Cue(2501,4007,"朝です。"),Cue(1027,3113,"青い空。"))
        val seen=mutableListOf<String>()
        val en=StudioTranslation.translateCues(studioTranslatableCues(ja),0) {
            seen.add(it.source); if(it.source==ja[0].text) "Morning.".toByteArray() else "Blue sky.".toByteArray()
        }
        assertEquals("Translation backend saw a reordered Japanese project",ja.map{it.text},seen)
        assertEquals(ja.map{it.startMs to it.endMs},en.map{it.startMs to it.endMs})
        assertNotEquals(studioCueFingerprint(ja),studioCueFingerprint(ja.reversed()))
    }
}
