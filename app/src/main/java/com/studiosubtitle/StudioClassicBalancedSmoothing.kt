package com.studiosubtitle

import java.math.BigDecimal
import java.math.RoundingMode

/** Pinned Faster-Whisper add_word_timestamps final subsegment timing heuristics. */
internal object StudioClassicBalancedSmoothing {
    data class Word(val slot: StudioClassicBalancedAllocation.Slot,
                    val startSeconds: Double, val endSeconds: Double)
    data class Segment(val allocation: StudioClassicBalancedAllocation.Segment,
                       val words: List<Word>, val startSeconds: Double, val endSeconds: Double)
    data class Result(val allocation: StudioClassicBalancedAllocation.Result,
                      val segments: List<Segment>, val lastSpeechTimestamp: Double)

    // CPython round(x, 2) rounds the actual IEEE value, not its shortest decimal spelling.
    internal fun roundCentisecond(x: Double): Double {
        require(x.isFinite())
        val r = BigDecimal(x).setScale(2, RoundingMode.HALF_EVEN).toDouble()
        return if (r == 0.0 && java.lang.Double.doubleToRawLongBits(x) < 0) -0.0 else r
    }
    fun smooth(allocation: StudioClassicBalancedAllocation.Result, seekFrame: Long,
               lastSpeechTimestamp: Double, checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        require(seekFrame >= 0 && lastSpeechTimestamp.isFinite() && lastSpeechTimestamp >= 0.0)
        val offset = seekFrame / 100.0
        val median = allocation.medianDurationSeconds
        val maxDuration = allocation.maxDurationSeconds
        var lastSpeech = lastSpeechTimestamp
        val out = allocation.segments.map { segment ->
            checkCancelled()
            var start = segment.input.startFrame / 100.0
            var end = segment.input.endFrame / 100.0
            val words = segment.visibleWords.map { slot ->
                checkCancelled()
                Word(slot, roundCentisecond(offset + slot.startSeconds),
                    roundCentisecond(offset + slot.endSeconds))
            }.toMutableList()
            if (words.isNotEmpty()) {
                if (words[0].endSeconds - lastSpeech > median * 4 &&
                    (words[0].endSeconds - words[0].startSeconds > maxDuration ||
                     (words.size > 1 && words[1].endSeconds - words[0].startSeconds > maxDuration * 2))) {
                    if (words.size > 1 && words[1].endSeconds - words[1].startSeconds > maxDuration) {
                        val boundary = maxOf(words[1].endSeconds / 2, words[1].endSeconds - maxDuration)
                        words[0] = words[0].copy(endSeconds=boundary)
                        words[1] = words[1].copy(startSeconds=boundary)
                    }
                    words[0] = words[0].copy(startSeconds=maxOf(0.0, words[0].endSeconds - maxDuration))
                }
                if (start < words[0].endSeconds && start - 0.5 > words[0].startSeconds) {
                    words[0] = words[0].copy(startSeconds=maxOf(0.0, minOf(words[0].endSeconds - median, start)))
                } else start = words[0].startSeconds
                val i = words.lastIndex
                if (end > words[i].startSeconds && end + 0.5 < words[i].endSeconds) {
                    words[i] = words[i].copy(endSeconds=maxOf(words[i].startSeconds + median, end))
                } else end = words[i].endSeconds
                lastSpeech = end
            }
            Segment(segment, words.toList(), start, end)
        }
        return Result(allocation, out, lastSpeech)
    }
}
