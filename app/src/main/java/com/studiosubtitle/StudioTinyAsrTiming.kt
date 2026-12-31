package com.studiosubtitle

import kotlin.math.roundToLong

/** Map upstream word bounds to readable Japanese cues, without fabricating word times. */
internal class StudioTinyAsrTiming(private val durationMs: Long) {
    data class Word(val text: String, val startSeconds: Double, val endSeconds: Double, val join: Boolean)
    init { require(durationMs > 0) }
    private var previousEnd = 0L

    // The upstream VAD/transducer emits 40ms-frame boundaries, including at most
    // the rounded/padded final frame. The source WAV duration is authoritative.
    fun piece(words: List<Word>): List<Cue> {
        val result = ArrayList<Cue>()
        var text = StringBuilder()
        var from = 0L
        var until = 0L
        fun flush() {
            if (text.isNotEmpty()) {
                check(until > from)
                result += Cue(from, until, text.toString())
                text = StringBuilder()
            }
        }
        for (word in words) {
            require(word.text.isNotBlank() && word.text.length <= 4096 &&
                word.text.none { it.isISOControl() }) { "TinyASR returned invalid word text." }
            require(word.startSeconds.isFinite() && word.endSeconds.isFinite() &&
                word.startSeconds >= 0 && word.endSeconds > word.startSeconds &&
                word.endSeconds <= (durationMs + 80L) / 1000.0) {
                "TinyASR returned words outside the audio timeline."
            }
            val start = (word.startSeconds * 1000).roundToLong().coerceAtMost(durationMs)
            val end = (word.endSeconds * 1000).roundToLong().coerceAtMost(durationMs)
            require(start >= previousEnd) { "TinyASR returned overlapping or out-of-order words." }
            if (end <= start) {
                require(start == durationMs && word.text.all { it in "。！？.!?…、，」』）" }) {
                    "TinyASR returned a word without a playable duration."
                }
                if (text.isNotEmpty()) text.append(word.text)
                continue
            }
            val separator = if (text.isNotEmpty() && !word.join) " " else ""
            if (text.isNotEmpty() && (start - until >= 800 || end - from > 5000 ||
                    text.codePointCount(0, text.length) + separator.length +
                        word.text.codePointCount(0, word.text.length) > 42)) flush()
            if (text.isEmpty()) from = start
            else if (!word.join) text.append(' ')
            text.append(word.text)
            until = end
            previousEnd = end
            if (word.text.trimEnd('」','』','）','"').lastOrNull() in listOf('。','！','？','!','?','.','…'))
                flush()
        }
        flush()
        return result
    }
}
