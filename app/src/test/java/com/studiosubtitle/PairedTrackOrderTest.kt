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

    @Test fun projectPreservesExplicitDigitsDuplicatesAndAssignsMissingWithoutCollisions() {
        val ids = listOf("0001", "", "0001", "987654321012345678901234567890", "")
        val text = ids.mapIndexed { i, id ->
            (if (id.isBlank()) "" else "$id\n") + "00:00:01,027 --> 00:00:03,113\n空${i}。"
        }.joinToString("\n\n").toByteArray()
        val cues = StudioSrtImport.parseProject(text)
        assertEquals(listOf("0001", "2", "0001", "987654321012345678901234567890", "3"), cues.map { it.sourceId })
        assertEquals(cues, StudioSrtImport.parseProject(Subtitle.projectSrt(cues).toByteArray()))
        assertNotEquals(studioCueFingerprint(cues), studioCueFingerprint(cues.map { it.copy(sourceId = null) }))
        assertNotEquals(studioCueFingerprint(cues), studioCueFingerprint(cues.reversed()))
    }
}
