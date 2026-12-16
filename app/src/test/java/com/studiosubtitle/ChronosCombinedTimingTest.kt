package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Test

class ChronosCombinedTimingTest {
    private val source = Cue(5000, 9000, "雨ですね。静かですね。")
    private val span = SampleSpan(80000, 144000)
    private val aligned = listOf(
        ChronosAlignedText.Unit("雨ですね。", .4, 1.6),
        ChronosAlignedText.Unit("静かですね。", 2.1, 4.0),
    )

    private fun onsets(vararg starts: Long): ByteArray = ByteBuffer.allocate(4 + 16 * starts.size)
        .order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(starts.size)
            for (start in starts) { putLong(start); putFloat(.1f); putInt(1) }
        }.array()

    @Test fun usesAlignedOnsetsAndPreservesEveryCharacterAndGroupEnd() {
        val cues = ChronosCombinedTiming.apply(source, span, aligned, onsets(40, 202), true)
        assertEquals(listOf(Cue(5400, 7100, "雨ですね。"), Cue(7100, 9000, "静かですね。")), cues)
        assertEquals(source.text, cues.joinToString("") { it.text })
    }

    @Test fun failedTimerKeepsAlignmentButDoesNotSplit() {
        val expected = listOf(source.copy(startMs = 5400))
        assertEquals(expected, ChronosCombinedTiming.apply(source, span, aligned, null, true))
        assertEquals(expected, ChronosCombinedTiming.apply(source, span, aligned, byteArrayOf(1, 2), true))
    }

    @Test fun missingAlignmentUsesWhisperOnsetWithoutSplitting() {
        assertEquals(listOf(source.copy(startMs = 5550)),
            ChronosCombinedTiming.apply(source, span, emptyList(), onsets(55, 202), true))
    }

    @Test fun doNotSplitOffARemovableResponseIfTheFilterIsEnabled() {
        val text = "雨ですね。はい。"
        val units = listOf(aligned.first(), ChronosAlignedText.Unit("はい。", 2.1, 4.0))
        assertEquals(listOf(Cue(5400, 9000, text)),
            ChronosCombinedTiming.apply(source.copy(text = text), span, units, onsets(40, 202), true))
        assertEquals(2, ChronosCombinedTiming.apply(source.copy(text = text), span, units, onsets(40, 202), false).size)
    }

    @Test fun mismatchedAlignmentCannotReplaceRecognizedText() {
        assertEquals(listOf(source), ChronosCombinedTiming.apply(source, span,
            aligned.map { it.copy(text = "別の字幕") }, onsets(40, 202), true))
    }
}
