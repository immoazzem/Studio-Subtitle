package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

/** Regroup-off combination: retain word times and add only justified subtitle boundaries. */
internal object ChronosCombinedTiming {
    fun apply(
        cue: Cue, span: SampleSpan, aligned: List<ChronosAlignedText.Unit>,
        timerPayload: ByteArray?, dropNonverbal: Boolean,
    ): List<Cue> {
        if (aligned.isEmpty()) return listOf(ChronosWhisperTiming.apply(cue, span, timerPayload))
        val audioStartMs = span.start / 16
        val frameSec = (span.end - span.start) / 16_000.0
        if (frameSec <= 0 || audioStartMs >= cue.endMs || aligned.joinToString("") { it.text } != cue.text) {
            return listOf(cue)
        }
        // Use real sample offsets. Only quantize at the subtitle boundary.
        fun absoluteMs(seconds: Double) =
            (span.start / 16.0 + seconds * 1000.0).roundToLong().coerceIn(audioStartMs, cue.endMs)
        val alignmentStartMs = absoluteMs(aligned.first().startSec)
        val unsplit = cue.copy(startMs = alignmentStartMs.takeIf { it < cue.endMs } ?: cue.startMs)
        val words = aligned.map { ChronosTimingPieces.Unit(it.text, it.startSec, it.endSec) }
        val timed = segments(timerPayload)
        if (timed.isEmpty()) return listOf(unsplit)
        val parts = ChronosTimingPieces.pieces(words, timed, frameSec,
            removable = { text ->
                text.isBlank() || text.codePoints().noneMatch { Character.isLetterOrDigit(it) } ||
                    (dropNonverbal && shouldDropChronosNonverbal(text))
            })
        if (parts.size < 2 || parts.flatten().joinToString("") { it.text } != cue.text) return listOf(unsplit)
        val result = parts.mapIndexed { i, part ->
            val start = absoluteMs(part.first().startSec)
            val end = if (i == parts.lastIndex) cue.endMs else absoluteMs(parts[i + 1].first().startSec)
            Cue(start, end, ChronosTimingPieces.text(part))
        }
        return if (result.any { it.endMs <= it.startMs || it.text.isEmpty() }) listOf(unsplit) else result
    }

    private fun segments(data: ByteArray?): List<ChronosTimingPieces.Segment> {
        if (data == null || data.size < 4 || (data.size - 4) % 16 != 0) return emptyList()
        val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val n = buffer.int
        if (n != (data.size - 4) / 16) return emptyList()
        return List(n) {
            val onset = buffer.long
            val noSpeech = buffer.float
            val hasText = buffer.int
            if (hasText !in 0..1 || !noSpeech.isFinite()) return emptyList()
            ChronosTimingPieces.Segment(onset.takeIf { it >= 0L }, noSpeech, hasText == 1)
        }
    }
}
