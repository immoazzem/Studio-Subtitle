package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChronosAlignedTextTest {
    private fun w(text: String, start: Double, end: Double = start + 0.15) =
        ChronosAlignedText.Unit(text, start, end)

    @Test fun restoresTheOriginalPunctuationAndMovesOnlyOpeningMarks() {
        val text = "「風、」　「雨」。♪"
        val result = ChronosAlignedText.attach(text, listOf(w("風", .2), w("雨", 1.3)), 2.0)
        assertEquals(listOf(w("「風、」　", .2), w("「雨」。♪", 1.3, 2.0)), result)
        assertEquals(text, result.joinToString("") { it.text })
    }

    @Test fun preservesNonBmpTextAndExactWhitespace() {
        val text = "𠮷野　 山"
        val result = ChronosAlignedText.attach(text, listOf(w("𠮷", .1), w("野", .3), w("山", .5)), 2.0)
        assertEquals(listOf("𠮷", "野　 ", "山"), result.map { it.text })
        assertEquals(text, result.joinToString("") { it.text })
    }

    @Test fun takesGapsFromBindingAndKeepsEndOfGroup() {
        val result = ChronosAlignedText.attach("夜…明け", listOf(w("夜", .1, .2), w("明け", .9, 1.2)), 2.57)
        assertEquals(listOf(w("夜…", .1, .2), w("明け", .9, 2.57)), result)
    }

    @Test fun doesNotGuessMissingSpokenCharactersOrChangeNormalization() {
        assertTrue(ChronosAlignedText.attach("春雨", listOf(w("雨", .1)), 3.0).isEmpty())
        assertTrue(ChronosAlignedText.attach("春雨", listOf(w("春", .1)), 3.0).isEmpty())
        assertTrue(ChronosAlignedText.attach("Ａ雨", listOf(w("A", .1), w("雨", .5)), 3.0).isEmpty())
    }

    @Test fun ignoresSpacesInBindingHeadsButNotInTheOriginal() {
        val text = "雨　雪、 風"
        val result = ChronosAlignedText.attach(text, listOf(w("雨　雪", .1), w("風", .8)), 2.0)
        assertEquals(listOf(w("雨　雪、 ", .1), w("風", .8, 2.0)), result)
    }
}
