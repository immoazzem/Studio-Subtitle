package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChronosTextTest {
    @Test fun animeRestoresOnlyMissingSentenceEndings() {
        for (ending in "。、!?…！？♪～") {
            val original = "おはよう$ending"
            assertEquals(original, cleanChronosAnime("　$original\t", dropNonverbal = false))
        }
        assertEquals("おはよう。", cleanChronosAnime("おはよう"))
        assertEquals("…あ。", cleanChronosAnime("…あ", dropNonverbal = false))
        assertEquals("声○2。", cleanChronosAnime("声○2"))
        assertEquals("声.。", cleanChronosAnime("声."))
        assertEquals("?？！", cleanChronosAnime("?？！", dropNonverbal = false))
        assertEquals("」。", cleanChronosAnime("」", dropNonverbal = false))
    }

    @Test fun animeDropsOnlyEllipsisArtifactsAndEmptySegments() {
        for (text in listOf("", "　", "…", "‥", "...", "．」", "…?!", "…！）", "…]", " …\u0085 ‥")) {
            assertEquals(text, "", cleanChronosAnime(text, dropNonverbal = false))
        }
        assertEquals("あ…", cleanChronosAnime("あ…", dropNonverbal = false))
        assertEquals("（…）。", cleanChronosAnime("（…）", dropNonverbal = false))
        assertEquals("…♡。", cleanChronosAnime("…♡", dropNonverbal = false))
    }

    @Test fun animeCollapsesThreeOrMoreConsecutiveRepeatedPhrases() {
        assertEquals("そう。", cleanChronosAnime("そうそうそうそう"))
        assertEquals("前に、なるほど！後ろ。", cleanChronosAnime("前に、なるほど！なるほど！なるほど！後ろ"))
        assertEquals("そうそう。", cleanChronosAnime("そうそう"))
        assertEquals("あああ。", cleanChronosAnime("あああ"))
        assertEquals("ああ。", cleanChronosAnime("ああああああ"))
        assertEquals("そう\nそう\nそう。", cleanChronosAnime("そう\nそう\nそう"))
        assertEquals("𠮷𠮷𠮷。", cleanChronosAnime("𠮷𠮷𠮷"))
        assertEquals("𠮷野。", cleanChronosAnime("𠮷野𠮷野𠮷野"))
        val twentyOne = "abcdefghijklmnopqrstu"
        assertEquals(twentyOne.repeat(3) + "。", cleanChronosAnime(twentyOne.repeat(3)))
    }

    @Test fun nonverbalDropsExactWholeCueTokensOrPunctuationOnly() {
        for (text in listOf("つ。", "ふ", "ふっ…", "切？", "は。 ", "え?", "あ！", "ん♪", "　はい。", "うん......", "『う、\nん』", "！？", "　", "・♡")) {
            assertTrue(text, shouldDropChronosNonverbal(text))
            assertEquals(text, "", cleanChronosAnime(text))
        }
        for (text in listOf("はいはい。", "うんうん。", "ううん。", "あ、うん。", "あー。", "あ、あ。", "はは。", "あっ!", "気持ちいい。", "あ。\nもう行こう。", "うん: yes", "あ～", "う[ん]")) {
            assertFalse(text, shouldDropChronosNonverbal(text))
            assertEquals(text, text.takeIf { it.last() in "。、!?…！？♪～" } ?: (text + "。"), cleanChronosAnime(text))
        }
    }

    @Test fun nonverbalCanBeDisabledAndRawTextRemainsUnchanged() {
        val raw = "　うん!  "
        assertEquals("", cleanChronosAnime(raw))
        assertEquals("うん!", cleanChronosAnime(raw, dropNonverbal = false))
        assertEquals("　うん!  ", raw)
    }
}
