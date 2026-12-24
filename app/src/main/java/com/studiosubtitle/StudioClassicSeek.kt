package com.studiosubtitle

/**
 * Model-free subset of pinned Faster-Whisper unbatched seek, in 10 ms acoustic frames.
 * The caller supplies the actual unpadded window extent. No decoder/preset is selected here.
 */
internal object StudioClassicSeek {
    enum class Timing { MEASURED, WINDOW_FALLBACK }
    data class Segment(val startFrame: Long, val endFrame: Long, val tokens: List<Int>, val timing: Timing)
    data class Step(val nextFrame: Long, val segments: List<Segment>, val retryTail: Boolean)
    const val modelFrames = 3000
    private const val timestamp = 50364 // pinned multilingual Tiny and Balanced
    private const val lastTimestamp = timestamp + 1500
    internal const val committedTerminalOverhangFrames = 4 // 40ms, measured QA boundary

    fun advance(
        seek: Long,
        contentEnd: Long,
        tokens: List<Int>,
        noSpeech: Boolean = false,
        checkCancelled: () -> Unit = {},
    ): Step = advanceInternal(seek,contentEnd,tokens,noSpeech,false,checkCancelled)

    /** CTA2 measured-commit route only. Retain raw final endpoint; do not
     * extend actual seek or DTW extent. Legacy CTA1/Tiny remain strict.
     */
    fun advanceCommitted(seek:Long,contentEnd:Long,tokens:List<Int>,checkCancelled:()->Unit={}):Step =
        advanceInternal(seek,contentEnd,tokens,false,true,checkCancelled)

    private fun advanceInternal(seek:Long,contentEnd:Long,tokens:List<Int>,noSpeech:Boolean,
        committed:Boolean,checkCancelled:()->Unit):Step {
        checkCancelled()
        require(seek in 0 until contentEnd && tokens.size <= 448) { "Invalid Classic seek input." }
        val size = minOf(modelFrames.toLong(), contentEnd - seek).toInt()
        val whole = seek + size
        if (noSpeech || tokens.isEmpty()) return Step(whole, emptyList(), false)
        fun isTime(id: Int) = id >= timestamp
        fun frame(id: Int) = (id - timestamp) * 2L
        val terminal = tokens.size >= 2 && !isTime(tokens[tokens.lastIndex - 1]) && isTime(tokens.last())
        fun checkedFrame(id: Int, finalEndpoint:Boolean=false): Long {
            val max=size.toLong()+(if(committed&&terminal&&finalEndpoint)committedTerminalOverhangFrames else 0)
            check(isTime(id) && frame(id) in 0..max) { "Classic timestamp falls outside the decoded window." }
            return Math.addExact(seek,frame(id))
        }
        check(tokens.all { it in 0..lastTimestamp }) { "Invalid Classic token." }
        if(committed){
            require(tokens.all{it in 0 until 50257||it in timestamp..lastTimestamp})
            var prev=-1L
            tokens.forEachIndexed{i,id->
                checkCancelled()
                if(isTime(id)){
                    checkedFrame(id,i==tokens.lastIndex)
                    val at=frame(id);require(at>=prev);prev=at
                }
            }
        }
        val cuts = (1 until tokens.size).filter {
            checkCancelled()
            isTime(tokens[it - 1]) && isTime(tokens[it])
        }.toMutableList()
        if (cuts.isEmpty()) {
            val endToken = tokens.lastOrNull(::isTime)
            val end = if (endToken == null || endToken == timestamp) whole else checkedFrame(endToken,terminal)
            val measured = terminal && isTime(tokens.first()) && tokens.first() == timestamp && end > seek
            val segments = if (tokens.any { !isTime(it) } && end > seek) listOf(
                Segment(seek, end, tokens.toList(), if (measured) Timing.MEASURED else Timing.WINDOW_FALLBACK)
            ) else emptyList()
            return Step(whole, segments, false)
        }
        if (terminal) cuts += tokens.size
        val result = mutableListOf<Segment>()
        var from = 0
        for (to in cuts) {
            checkCancelled()
            val part = tokens.subList(from, to)
            val start = checkedFrame(part.first())
            val end = checkedFrame(part.last(),terminal&&to==tokens.size)
            check(end >= start && (result.isEmpty() || start >= result.last().endFrame)) {
                "Non-monotonic Classic timestamps."
            }
            if (end > start && part.any { !isTime(it) }) result += Segment(start, end, part.toList(), Timing.MEASURED)
            from = to
        }
        val next = if (terminal) whole else checkedFrame(tokens[from - 1])
        check(next > seek && next <= whole) { "Classic seek did not advance." }
        checkCancelled()
        return Step(next, result, !terminal && next < whole)
    }
}

