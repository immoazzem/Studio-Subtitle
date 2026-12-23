package com.studiosubtitle

import java.io.File
import kotlin.math.roundToLong

/** QA-only bounded full one-window decode; no VAD/long-job or silence policy. */
internal object StudioClassicBalancedExport {
    enum class Status { COMPLETE, EMPTY_DECODE }
    data class Result(val status: Status, val raw: StudioClassicBalancedWords.Result,
                      val smoothing: StudioClassicBalancedSmoothing.Result?, val cues: List<Cue>, val srt: String)
    private fun frames(samples: Int): Int {
        require(samples in 320..480_000 && samples % 160 == 0) { "Balanced export requires a full 10ms-aligned PCM window." }
        return samples / 160
    }
    fun decodeVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): Result {
        checkCancelled(); frames(pcm.size)
        return render(StudioClassicBalancedNative.decodeWordsVerified(directory, pcm, checkCancelled), pcm.size, checkCancelled)
    }
    internal fun render(raw: StudioClassicBalancedWords.Result, sampleCount: Int,
                        checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        val n = frames(sampleCount); val endMs = n * 10L; val endSeconds = n / 100.0
        val gen = raw.raw.generation
        require(!gen.capped && !gen.noSpeech && gen.ids.size + 4 < 448) { "Incomplete Balanced decode." }
        if (gen.ids.isEmpty()) {
            require(raw.words.isEmpty() && raw.raw.path.isEmpty() && raw.raw.probabilities.isEmpty())
            return Result(Status.EMPTY_DECODE, raw, null, emptyList(), "")
        }
        require(gen.ids.all { it in 0..50256 || it in 50364..51864 }) { "Unexpected Balanced special token." }
        val textIds = gen.ids.filter { it < 50257 }
        require(textIds.isNotEmpty() && raw.raw.path.isNotEmpty() && raw.raw.probabilities.size == textIds.size &&
            raw.words.flatMap { it.ids } == textIds) { "Incomplete Balanced measured word coverage." }
        require(raw.words.all { it.startMs >= 0 && it.endMs >= it.startMs && it.endMs.toLong() <= endMs })
        val step = StudioClassicSeek.advance(0L, n.toLong(), gen.ids, false, checkCancelled)
        require(!step.retryTail && step.nextFrame == n.toLong() && step.segments.isNotEmpty() &&
            step.segments.all { it.timing == StudioClassicSeek.Timing.MEASURED } &&
            step.segments.flatMap { s -> s.tokens.filter { it < 50257 } } == textIds) { "Incomplete or unmeasured Balanced timestamp coverage." }
        val allocation = StudioClassicBalancedAllocation.allocate(raw.words, step.segments, checkCancelled)
        require(allocation.segments.none { it.crossedBoundary }) { "Balanced word group crosses a timestamp segment." }
        val smoothed = StudioClassicBalancedSmoothing.smooth(allocation, 0L, 0.0, checkCancelled)
        val cues = mutableListOf<Cue>()
        var priorEnd = 0.0
        for (s in smoothed.segments) {
            checkCancelled()
            require(s.words.isNotEmpty())
            require(s.startSeconds.isFinite() && s.endSeconds.isFinite() && s.startSeconds >= priorEnd &&
                s.endSeconds > s.startSeconds && s.endSeconds <= endSeconds) { "Invalid Balanced cue bounds." }
            var wordEnd = s.startSeconds
            for (w in s.words) {
                require(w.startSeconds.isFinite() && w.endSeconds.isFinite() && w.startSeconds >= wordEnd &&
                    w.endSeconds >= w.startSeconds && w.endSeconds <= s.endSeconds) { "Invalid Balanced word bounds." }
                wordEnd = w.endSeconds
            }
            val text = s.words.joinToString("") { it.slot.merged.text }
            require(text.isNotBlank() && text.none { it.isISOControl() && it != '\n' && it != '\t' } &&
                text.split('\n').all { it.isNotBlank() }) { "Balanced text cannot be serialized losslessly." }
            val start = (s.startSeconds * 1000).roundToLong(); val end = (s.endSeconds * 1000).roundToLong()
            require(start >= (cues.lastOrNull()?.endMs ?: 0L) && end > start && end <= endMs)
            cues += Cue(start, end, text)
            priorEnd = s.endSeconds
        }
        require(cues.joinToString("") { it.text } == raw.words.joinToString("") { it.text } &&
            smoothed.segments.flatMap { s -> s.words.flatMap { it.slot.merged.ids } } == textIds) { "Balanced cue export lost text/tokens." }
        checkCancelled()
        val srt = Subtitle.srt(cues, preserveRecognizerSpacing = true)
        return Result(Status.COMPLETE, raw, smoothed, cues.toList(), srt)
    }
}
