package com.studiosubtitle

import kotlin.math.exp
import kotlin.math.ln

/** Bounded high-level policy for the official multilingual tokenizer, Japanese
 * transcription and timestamped FP32 prefill. This does not implement beam search.
 * Pinned OpenAI decoding.py's truthiness check means max_initial_timestamp=0.0
 * has NO index cap, not "force token <|0.00|>". Verified against the Python filters. */
internal object StudioFidelityTinyPolicy {
    const val vocab = 51865
    const val eot = 50257
    const val sot = 50258
    const val previous = 50361
    const val noSpeech = 50362
    const val noTimestamps = 50363
    const val firstTimestamp = 50364
    private val suppressed = intArrayOf(1,2,7,8,9,10,14,25,26,27,28,29,31,58,59,60,61,62,63,90,91,92,93,
        359,503,522,542,873,893,902,918,922,931,1350,1853,1982,2460,2627,3246,3253,3268,3536,3846,3961,
        4183,4667,6585,6647,7273,9061,9383,10428,10929,11938,12033,12331,12562,13793,14157,14635,15265,
        15618,16553,16604,18362,18956,20075,21675,22520,26130,26161,26435,28279,29464,31650,32302,32470,
        36865,42863,47425,49870,50254,50258,50358,50359,50360,50361,50362)
    fun initial(prompt: IntArray): IntArray {
        require(prompt.all { it in 0 until eot } && prompt.size <= StudioFidelityTinyDecoder.maxPrefix-4)
        return (if (prompt.isEmpty()) intArrayOf() else intArrayOf(previous) + prompt) + intArrayOf(sot,50266,50359)
    }
    fun noSpeechProbability(rawAtSot: FloatArray): Double {
        require(rawAtSot.size == vocab && rawAtSot.all { it.isFinite() })
        val m = rawAtSot.maxOrNull()!!.toDouble()
        return exp(rawAtSot[noSpeech]-m) / rawAtSot.sumOf { exp(it-m) }
    }
    fun filtered(raw: FloatArray, sampled: IntArray): FloatArray {
        require(raw.size == vocab && raw.all { it.isFinite() })
        require(sampled.size <= StudioFidelityTinyDecoder.maxPrefix && sampled.all { it in 0 until vocab })
        val r = raw.copyOf()
        val impossible = Float.NEGATIVE_INFINITY
        if (sampled.isEmpty()) { r[220]=impossible; r[eot]=impossible }
        for (id in suppressed) r[id]=impossible
        r[noTimestamps]=impossible
        val last = sampled.lastOrNull()?.let { it >= firstTimestamp } ?: false
        val penultimate = sampled.size < 2 || sampled[sampled.size-2] >= firstTimestamp
        if (last) {
            if (penultimate) r.fill(impossible,firstTimestamp,vocab) else r.fill(impossible,0,eot)
        }
        sampled.lastOrNull { it >= firstTimestamp }?.let {
            val cutoff = if (last && !penultimate) it else it+1
            r.fill(impossible,firstTimestamp,cutoff)
        }
        if (sampled.isEmpty()) r.fill(impossible,0,firstTimestamp)
        // The identical softmax denominator cancels when comparing timestamp mass to max text.
        // Compute stably in double; gates also compare the entire finite mask to PyTorch float32.
        var tm = impossible; var mx = impossible
        for (i in 0 until firstTimestamp) mx=maxOf(mx,r[i])
        for (i in firstTimestamp until vocab) tm=maxOf(tm,r[i])
        if (tm.isFinite()) {
            var sum = 0.0
            for (i in firstTimestamp until vocab) sum += exp(r[i].toDouble()-tm)
            if (tm+ln(sum)>mx) r.fill(impossible,0,firstTimestamp)
        }
        require(r.any { it.isFinite() }) { "No permitted next token; no decoder fallback." }
        return r
    }
    fun top2(values: FloatArray): IntArray {
        require(values.size==vocab)
        var a=-1; var b=-1
        for (i in values.indices) if (values[i].isFinite()) {
            if (a<0 || values[i]>values[a]) { b=a;a=i }
            else if (b<0 || values[i]>values[b]) b=i
        }
        require(b>=0) { "Diagnostic expected two distinct legal candidates." }
        return intArrayOf(a,b)
    }
}
