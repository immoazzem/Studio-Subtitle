package com.studiosubtitle

import com.studiosubtitle.ChronosAlignment.Reason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ChronosAlignmentTest {
    private data class UnitFixture(val text: String, val start: Long, val end: Long)
    private data class WordFixture(val word: UnitFixture, val chars: List<UnitFixture>)
    private fun unit(text: String, start: Long, end: Long) = UnitFixture(text, start, end)
    private fun word(text: String, start: Long, end: Long, chars: List<UnitFixture> = listOf(unit(text, start, end))) =
        WordFixture(unit(text, start, end), chars)

    private fun wire(vararg words: WordFixture): ByteArray {
        val buffer = ByteBuffer.allocate(4096).order(ByteOrder.LITTLE_ENDIAN)
        fun put(value: UnitFixture) {
            buffer.putLong(value.start).putLong(value.end)
            val text = value.text.toByteArray(Charsets.UTF_8)
            buffer.putInt(text.size).put(text)
        }
        buffer.putInt(words.size)
        for ((head, chars) in words) {
            put(head)
            buffer.putInt(chars.size)
            chars.forEach(::put)
        }
        return buffer.array().copyOf(buffer.position())
    }

    private val raw = Cue(5_000, 10_000, "多くの　場合、")
    private fun probePayload() = wire(
        word("多", 180, 182), word("く", 202, 204), word("の", 212, 214),
        word("場", 226, 228), word("合、", 236, 238, listOf(unit("合", 236, 238), unit("、", 0, 0))),
    )

    @Test fun probeFixtureMovesOnlyDisplayedOnsetAndUsesAbsoluteMilliseconds() {
        // First five units measured in the upstream model's native ABI proof.
        val mapped = ChronosAlignment.apply(raw, probePayload())
        assertTrue(mapped.aligned)
        assertEquals(Cue(6_800, 10_000, raw.text), mapped.cue)
        assertEquals(Reason.ALIGNED, mapped.reason)
        assertEquals("00:00:06,800 --> 00:00:10,000", Subtitle.srt(listOf(mapped.cue)).lines()[1])
        assertEquals("00:00:05,000 --> 00:00:10,000", Subtitle.srt(listOf(raw)).lines()[1])
    }

    @Test fun trueZeroSurvivesSymbolsAndSupplementaryCharactersAreNotSplit() {
        val cue = Cue(40, 1040, "𠮷、田 ※ 様")
        val mapped = ChronosAlignment.apply(cue, wire(
            word("𠮷、", 0, 2, listOf(unit("𠮷", 0, 2))), word("田", 4, 6), word("様", 16, 20),
        ), finalVadEndMs = 1000)
        assertTrue(mapped.aligned)
        assertEquals(cue.copy(endMs = 1000), mapped.cue)
    }

    @Test fun missingSpokenCharacterAndZeroPositionFallbackNeverAlterText() {
        val wrongControl = Cue(0, 9_500, "明日は雨で、祭りは中止でした。")
        val partial = wire(word("明", 180, 182), word("日", 212, 214), word("は", 236, 238))
        assertEquals(Reason.TEXT_MISMATCH, ChronosAlignment.apply(wrongControl, partial).reason)
        val raw = Cue(0, 2_000, "お祭り")
        val missing = ChronosAlignment.apply(raw, wire(word("お", 10, 12), word("祭", 0, 0), word("り", 22, 24)))
        assertEquals(Reason.INCOMPLETE_MAPPING, missing.reason)
        assertSame(raw, missing.cue)
        assertEquals(Reason.INCOMPLETE_MAPPING, ChronosAlignment.apply(raw,
            wire(word("お", 10, 12), word("祭", 15, 17, emptyList()), word("り", 22, 24))).reason)
    }

    @Test fun invalidMonotonicityBoundsAndOneSyllableFallback() {
        val raw = Cue(0, 1000, "あいう")
        assertEquals(Reason.INVALID_BOUNDS, ChronosAlignment.apply(raw,
            wire(word("あ", 1, 4), word("い", 3, 7), word("う", 17, 19))).reason)
        assertEquals(Reason.INVALID_BOUNDS, ChronosAlignment.apply(raw,
            wire(word("あ", 1, 4), word("い", 5, 7), word("う", 99, 101))).reason)
        val short = Cue(0, 10_000, "ぬ")
        assertEquals(Reason.SHORT_TEXT, ChronosAlignment.apply(short, wire(word("ぬ", 474, 476))).reason)
    }

    @Test fun narrowClusterAndMalformedTransportFallback() {
        val cue = Cue(0, 1200, "あいう")
        assertEquals(Reason.COLLAPSED, ChronosAlignment.apply(cue,
            wire(word("あ", 1, 3), word("い", 3, 5), word("う", 5, 7))).reason)
        val valid = probePayload()
        val malformedUtf8 = valid.copyOf().also { it[24] = 0xff.toByte() }
        val abusiveCount = byteArrayOf(-1, -1, -1, 0x7f)
        for (payload in listOf(malformedUtf8, abusiveCount, valid.copyOf(valid.size - 1), valid + 1.toByte())) {
            val mapped = ChronosAlignment.apply(raw, payload)
            assertEquals(Reason.MALFORMED_PAYLOAD, mapped.reason)
            assertFalse(mapped.aligned)
            assertSame(raw, mapped.cue)
        }
    }
}
