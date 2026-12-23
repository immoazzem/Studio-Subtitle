package com.studiosubtitle

/** Pinned Faster-Whisper whole-slot allocation, before output rounding/segment smoothing. */
internal object StudioClassicBalancedAllocation {
    data class Slot(val measured: StudioClassicBalancedWords.Word,
                    val merged: StudioClassicBalancedWords.Word,
                    val startSeconds: Double, val endSeconds: Double)
    data class Segment(val input: StudioClassicSeek.Segment,
                       val slots: List<Slot>, val requestedStart: Int, val requestedEnd: Int,
                       val consumedStart: Int, val consumedEnd: Int) {
        // Desktop consumes entire merged word slots, even if they straddle a segment boundary.
        val crossedBoundary: Boolean get() = requestedStart != consumedStart || requestedEnd != consumedEnd
        val tokenDelta: Int get() = (consumedEnd-consumedStart)-(requestedEnd-requestedStart)
        val visibleWords: List<Slot> get() = slots.filter { it.merged.text.isNotEmpty() }
    }
    data class Result(val slots: List<Slot>, val segments: List<Segment>,
                      val medianDurationSeconds: Double, val maxDurationSeconds: Double)
    fun allocate(words: List<StudioClassicBalancedWords.Word>, segments: List<StudioClassicSeek.Segment>,
                 checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        val duration = StudioClassicBalancedDuration.adjust(words, checkCancelled)
        val merged = StudioClassicBalancedPunctuation.merge(words, checkCancelled=checkCancelled)
        val slots = words.indices.map { i ->
            checkCancelled()
            val a = duration.words[i]
            Slot(a.measured, merged[i], a.startSeconds, a.endSeconds)
        }
        val expected = segments.map { s ->
            checkCancelled()
            require(s.tokens.all { it >= 0 })
            s.tokens.filter { it < 50257 }
        }
        val rawIds = words.flatMap { it.ids }
        require(rawIds.all { it in 0 until 50257 } && rawIds == expected.flatten()) { "Incomplete Balanced segment token coverage." }
        require(rawIds == merged.flatMap { it.ids } &&
            words.joinToString("") { it.text } == merged.joinToString("") { it.text } &&
            merged.all { it.ids.isEmpty() == it.text.isEmpty() }) { "Balanced punctuation grouping lost tokens/text." }
        val allocated = mutableListOf<Segment>()
        var cursor = 0; var requested = 0; var consumed = 0
        for (i in segments.indices) {
            checkCancelled()
            val target = expected[i].size
            val begin = cursor; val start = consumed
            var saved = 0
            while(cursor < slots.size && saved < target) {
                checkCancelled()
                saved += slots[cursor].merged.ids.size
                cursor++
            }
            consumed += saved
            allocated += Segment(segments[i], slots.subList(begin,cursor).toList(),
                requested, requested+target, start, consumed)
            requested += target
        }
        // Upstream may leave zero-token blank slots at the end; retain them in Result.slots.
        require(consumed == rawIds.size && slots.drop(cursor).all { it.merged.ids.isEmpty() && it.merged.text.isEmpty() }) { "Incomplete Balanced word allocation." }
        require(allocated.flatMap { a -> a.slots.flatMap { it.merged.ids } } == rawIds)
        return Result(slots, allocated, duration.medianDurationSeconds, duration.maxDurationSeconds)
    }
}
