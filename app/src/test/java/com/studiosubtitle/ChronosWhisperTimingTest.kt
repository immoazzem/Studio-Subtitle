package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class ChronosWhisperTimingTest {
    private data class Segment(val onset: Long, val noSpeech: Float = 0.1f, val hasText: Int = 1)
    private val cue = Cue(1000, 3000, "雨ですね。もう少しここにいましょう。")
    private val group = SampleSpan(16000, 48000)

    private fun payload(vararg segments: Segment): ByteArray =
        ByteBuffer.allocate(4 + segments.size * 16).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(segments.size)
            segments.forEach { putLong(it.onset); putFloat(it.noSpeech); putInt(it.hasText) }
        }.array()

    @Test fun movesStartOnlyAndNeverSplitsOrReplacesText() {
        assertEquals(cue.copy(startMs = 1230),
            ChronosWhisperTiming.apply(cue, group, payload(Segment(23), Segment(115))))
    }

    @Test fun skipsNoTextMissingOnsetAndAtOrAboveThreshold() {
        val segments = payload(Segment(1, hasText = 0), Segment(-1),
            Segment(5, noSpeech = .6f), Segment(12, noSpeech = .99f), Segment(37, noSpeech = .59999996f))
        assertEquals(cue.copy(startMs = 1370), ChronosWhisperTiming.apply(cue, group, segments))
    }

    @Test fun reportedUnknownProbabilityStillCounts() {
        assertEquals(cue.copy(startMs = 1250),
            ChronosWhisperTiming.apply(cue, group, payload(Segment(25, noSpeech = -1f))))
    }

    @Test fun doesNotUndoExistingVadDisplayStart() {
        val alreadyRefined = cue.copy(startMs = 1350)
        assertEquals(alreadyRefined, ChronosWhisperTiming.apply(alreadyRefined, group, payload(Segment(20))))
        assertEquals(alreadyRefined.copy(startMs = 1410),
            ChronosWhisperTiming.apply(alreadyRefined, group, payload(Segment(41))))
    }

    @Test fun firstCountedOutsideTheFrameDoesNotFallThroughToLaterSegment() {
        assertEquals(cue, ChronosWhisperTiming.apply(cue, group, payload(Segment(200), Segment(15))))
        assertEquals(cue, ChronosWhisperTiming.apply(cue, group, payload(Segment(Long.MAX_VALUE))))
    }

    @Test fun preservesAbsoluteFrameOffsetAndSubMillisecondGroupBounds() {
        val offset = SampleSpan(123456789, 123460200)
        val input = Cue(offset.start / 16, offset.end / 16, cue.text)
        assertEquals(input.copy(startMs = (offset.start + 7 * 160L) / 16),
            ChronosWhisperTiming.apply(input, offset, payload(Segment(7))))
        val tiny = SampleSpan(30, 191)
        val tinyCue = Cue(1, 11, cue.text)
        assertEquals(tinyCue, ChronosWhisperTiming.apply(tinyCue, tiny, payload(Segment(1))))
    }

    @Test fun missingEmptyOrMalformedMetadataKeepsTheCue() {
        val badCount = payload(Segment(7)).also { it[0] = 2 }
        for (bad in listOf(null, payload(), badCount, payload(Segment(7)).copyOf(9),
            payload(Segment(7), Segment(8, hasText = 8)), payload(Segment(7, noSpeech = Float.NaN)))) {
            assertEquals(cue, ChronosWhisperTiming.apply(cue, group, bad))
        }
    }
}
