package com.studiosubtitle

/** Strict QA-only measured committed window. Caller must handle empty/capped/pending-only
 * explicitly; this stage never converts a missing measurement into silence or completion.
 */
internal object StudioClassicCommittedTiming {
    private const val maxFrames=8_640_000L // bounded 24h compact timeline for this QA stage
    data class Result(val raw: StudioClassicBalancedWords.CommittedResult,
                      val smoothing: StudioClassicBalancedSmoothing.Result,
                      val nextFrame: Long, val lastSpeechTimestamp: Double,
                      val pending: List<Int>)

    internal fun finalSeek(seek: Long, frames: Int, tentative: Int, terminal: Boolean, lastWordEnd: Double): Long {
        require(frames in 2..3000&&seek in 0..maxFrames-frames&&tentative in 1..frames)
        val end=seek+frames
        val offset=seek/100.0
        require(lastWordEnd.isFinite()&&lastWordEnd in offset..end/100.0)
        require(!terminal||tentative==frames)
        // Desktop round(last_word_end * frames_per_second) uses ties-to-even.
        val next=if(!terminal&&lastWordEnd>offset)Math.rint(lastWordEnd*100.0).toLong() else seek+tentative
        require(next in seek+1..end){"Classic Balanced measured seek did not advance."}
        return next
    }

    fun measure(raw: StudioClassicBalancedWords.CommittedResult, seek: Long,
                lastSpeechTimestamp: Double, checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        val a=raw.raw
        require(a.frames in 2..3000&&seek in 0..maxFrames-a.frames&&lastSpeechTimestamp.isFinite()&&
            lastSpeechTimestamp in 0.0..seek/100.0)
        val selected=StudioClassicBalancedWords.committedIds(a,checkCancelled)
        val plan=requireNotNull(a.plan)
        require(selected.isNotEmpty()&&raw.words.isNotEmpty()&&raw.words.flatMap{it.ids}==selected)
        // Recheck raw word boundaries and mean confidence against the actual path/prob rows.
        val jumps=IntArray(selected.size+1){-1};var row=-1
        for((r,c) in a.path){checkCancelled();if(r!=row)jumps[r]=c*20;row=r}
        require(jumps.all{it>=0})
        var consumed=0
        for(w in raw.words){
            checkCancelled()
            require(w.ids.isNotEmpty()&&w.text.isNotEmpty())
            val next=consumed+w.ids.size
            require(next<=selected.size&&w.startMs==jumps[consumed]&&w.endMs==jumps[next]&&
                w.startMs>=0&&w.endMs>=w.startMs&&w.endMs<=a.frames*10&&
                w.confidence==a.probabilities.subList(consumed,next).map{it.toDouble()}.average())
            consumed=next
        }
        require(consumed==selected.size)
        val end=seek+a.frames
        val step=StudioClassicSeek.advanceCommitted(seek,end,a.generation.ids,checkCancelled)
        require(step.nextFrame==seek+plan.nextFrame&&
            step.segments.flatMap{s->s.tokens.filter{it<50257}}==selected)
        val alloc=StudioClassicBalancedAllocation.allocate(raw.words,step.segments,checkCancelled)
        require(alloc.segments.none{it.crossedBoundary}){"Balanced word group crosses committed timestamp segment."}
        val smoothed=StudioClassicBalancedSmoothing.smooth(alloc,seek,lastSpeechTimestamp,checkCancelled)
        var prior=seek/100.0
        for(s in smoothed.segments){
            checkCancelled()
            require(s.words.isNotEmpty()&&s.startSeconds.isFinite()&&s.endSeconds.isFinite()&&
                s.startSeconds>=prior&&s.endSeconds>s.startSeconds&&s.endSeconds<=end/100.0)
            var wEnd=s.startSeconds
            for(w in s.words){
                checkCancelled()
                require(w.startSeconds.isFinite()&&w.endSeconds.isFinite()&&w.startSeconds>=wEnd&&
                    w.endSeconds>=w.startSeconds&&w.endSeconds<=s.endSeconds)
                wEnd=w.endSeconds
            }
            prior=s.endSeconds
        }
        val words=smoothed.segments.flatMap{it.words}
        require(words.isNotEmpty()&&words.flatMap{it.slot.merged.ids}==selected&&
            words.joinToString(""){it.slot.merged.text}==raw.words.joinToString(""){it.text})
        val last=words.last().endSeconds
        val next=finalSeek(seek,a.frames,plan.nextFrame,plan.terminal,last)
        checkCancelled()
        return Result(raw,smoothed,next,last,plan.pending)
    }
}

