package com.studiosubtitle

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioTranslationTest {
    private fun bytes(s: String) = s.toByteArray(Charsets.UTF_8)
    private val cues = listOf(
        Cue(500, 1000, "おはよう。"), Cue(900, 1700, "  Already in English.  "),
        Cue(2050, 3031, "田中さん、元気？"), Cue(3000, 4501, "公園へ行こう。"),
        Cue(4501, 6000, "今日は晴れ。"),
    )
    private val english = mapOf(1 to "Good morning.", 3 to "How are you, 田中さん?", 4 to "Let's go to the park.",
        5 to "It's sunny today.")
    @Test fun savedCuePathKeepsOrderExactBoundariesAndOriginalEnglish() {
        val progress = mutableListOf<Pair<Int, Int>>()
        val requests = mutableListOf<StudioTranslation.Request>()
        val result = StudioTranslation.translateCues(cues, 2, progress = { a, b -> progress.add(a to b) }) {
            requests.add(it)
            bytes(english.getValue(it.cueId))
        }
        assertEquals(listOf(1, 3, 4, 5), requests.map { it.cueId })
        assertEquals(cues.take(2).map { it.text }, requests[1].previousSource)
        assertEquals((0..5).map { it to 5 }, progress)
        assertEquals(cues.map { it.startMs to it.endMs }, result.map { it.startMs to it.endMs })
        assertSame(cues[1], result[1])
        assertEquals("田中さん、元気？", cues[2].text)
        assertEquals("How are you, 田中さん?", result[2].text)
    }

    @Test fun contextIsBoundedAndHasOnlyPreviousSource() {
        for (count in listOf(0, 2, 4)) {
            StudioTranslation.translateCues(cues, count) {
                if (it.cueId == 5) assertEquals(cues.take(4).takeLast(count).map { c -> c.text }, it.previousSource)
                bytes(english.getValue(it.cueId))
            }
        }
        val request = StudioTranslation.Request(4, "「公園」\n行こう。", listOf("名前は \"田中\"。"))
        val prompt = StudioTranslation.prompt(request)
        assertTrue(prompt.contains("CONTEX" + "T: [\"名前は \\\"田中\\\"。\"]"))
        assertTrue(prompt.endsWith("CURRENT_SOURCE: \"「公園」\\n行こう。\""))
    }

    @Test fun srtPreservesBomIdsTimeHeadersBlankLinesAndUntouchedText() {
        val source = "\uFEFF009\r\n00:00:00,500 --> 00:00:01,000\r\nおはよう。\r\n\r\n\r\n12\r\n00:00:01,000 --> 00:00:02,000\r\n  Already in English.  "
        val original = bytes(source)
        val result = StudioTranslation.translateSrt(original) {
            assertEquals(9, it.cueId)
            bytes("Good morning.\nNice to see you.")
        }
        assertEquals(source.replace("おはよう。", "Good morning.\r\nNice to see you."), result.toString(Charsets.UTF_8))
        assertArrayEquals(bytes(source), original)
    }

    @Test fun entireMalformedInputFailsBeforeTranslatingAnyCue() {
        val source = "1\n00:00:00,000 --> 00:00:01,000\nありがとう。"
        val malformed = listOf(bytes("$source\n2\n00:00:01,000 --> 00:00:02,000\nはい。"),
            bytes("$source\n\nxyz\n壊れた"), bytes("$source\n\n2\n00:00:01,000 --> 00:00:02,000\n"),
            bytes(source) + 0xff.toByte())
        var calls = 0
        for (input in malformed) assertThrows(StudioTranslation.Failure::class.java) {
            StudioTranslation.translateSrt(input) { calls++; bytes("Thanks.") }
        }
        assertThrows(StudioTranslation.Failure::class.java) {
            StudioTranslation.translateCues(cues + Cue(8_000, 9_000, " ")) { calls++; bytes("Thanks.") }
        }
        assertEquals(0, calls)
    }

    @Test fun invalidResponsesFailWithoutReturningPartialTrack() {
        val allBad = listOf(bytes(""), bytes("  "), bytes("元気？"), bytes("Translation: I'm well."),
            bytes("I'm well.\n\nAnother block."), bytes("I'm well.\nNote: an explanation."),
            bytes("Here is the English translation: I'm well."),
            bytes("00:00:02,000 --> 00:00:03,000\nI'm well."),
            bytes("{\"text\":\"I'm well.\"}"), bytes("<think>internal</think>Fine."), byteArrayOf(-1))
        allBad.forEach { bad ->
            assertThrows(StudioTranslation.Failure::class.java) {
                StudioTranslation.translateCues(cues) { if (it.cueId == 1) bytes("Good morning.") else bad }
            }
        }
        assertEquals("おはよう。", cues[0].text)
    }

    @Test fun ordinaryApologiesAreValidAndRefusalCanRetryWithNoContext() {
        val source = listOf(Cue(0, 1, "おはよう。"), Cue(1, 2, "ごめんなさい。"), Cue(2, 3, "仕方ない。"))
        val seen = mutableListOf<Pair<Int, Int>>()
        val result = StudioTranslation.translateCues(source) {
            seen.add(it.cueId to it.previousSource.size)
            when (it.cueId) {
                1 -> bytes("Good morning.")
                2 -> if (it.previousSource.isNotEmpty()) bytes("I'm sorry, I cannot translate that.") else bytes("I'm sorry.")
                else -> bytes("I can't help it.")
            }
        }
        assertEquals(listOf("Good morning.", "I'm sorry.", "I can't help it."), result.map { it.text })
        assertEquals(listOf(1 to 0, 2 to 1, 2 to 0, 3 to 2), seen)
    }

    @Test fun encodedContextBudgetNeverTruncatesCurrentSourceOrRetriesEngineError() {
        val source = listOf(Cue(0, 1, "あ".repeat(345)), Cue(1, 2, "言葉"), Cue(2, 3, "公園。"))
        val count = mutableListOf<Int>()
        assertThrows(StudioTranslation.Failure::class.java) {
            StudioTranslation.translateCues(source, 4) {
                count.add(it.cueId)
                if (it.cueId == 3) {
                    assertEquals(listOf("言葉"), it.previousSource)
                    assertEquals("公園。", it.source)
                    error("native error")
                }
                bytes("A phrase.")
            }
        }
        assertEquals(listOf(1, 2, 3), count)
    }

    @Test fun cancelImmediatelyAfterBackendDoesNotAdvanceOrReturn() {
        var cancelled = false
        val progress = mutableListOf<Int>()
        assertThrows(CancellationException::class.java) {
            StudioTranslation.translateCues(cues, checkCancelled = { if (cancelled) throw CancellationException() },
                progress = { done, _ -> progress.add(done) }) {
                cancelled = true
                bytes("Good morning.")
            }
        }
        assertEquals(listOf(0), progress)
    }
}
