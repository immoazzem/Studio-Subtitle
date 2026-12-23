package com.studiosubtitle

/** Pinned Faster-Whisper add_word_timestamps duration adjustment (before punctuation merge).
 * Measured times remain untouched. Adjusted seconds retain upstream Double arithmetic.
 */
internal object StudioClassicBalancedDuration {
    data class AdjustedWord(val measured: StudioClassicBalancedWords.Word,
                            val startSeconds: Double, val endSeconds: Double)
    data class Result(val words: List<AdjustedWord>, val medianDurationSeconds: Double,
                      val maxDurationSeconds: Double)
    fun adjust(words: List<StudioClassicBalancedWords.Word>, checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        val out=words.map { w ->
            checkCancelled()
            require(w.startMs >= 0 && w.endMs >= w.startMs)
            AdjustedWord(w,w.startMs/1000.0,w.endMs/1000.0)
        }.toMutableList()
        val durations=out.map { it.endSeconds-it.startSeconds }.filter { it!=0.0 }.sorted()
        val n=durations.size
        val median=minOf(0.7,when {
            n==0 -> 0.0
            n%2==1 -> durations[n/2]
            else -> (durations[n/2-1]+durations[n/2])/2.0
        })
        val max=median*2.0
        if(n>0) for(i in 1 until out.size) {
            checkCancelled()
            val cur=out[i]
            if(cur.endSeconds-cur.startSeconds > max) {
                if(".。!！?？".contains(cur.measured.text)) out[i]=cur.copy(endSeconds=cur.startSeconds+max)
                else if(".。!！?？".contains(out[i-1].measured.text)) out[i]=cur.copy(startSeconds=cur.endSeconds-max)
            }
        }
        return Result(out.toList(),median,max)
    }
}
