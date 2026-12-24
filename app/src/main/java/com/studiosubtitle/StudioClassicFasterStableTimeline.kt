package com.studiosubtitle

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Pure Classic Faster post-ASR timeline stages, after batched word timing.
 * Models are not loaded by this class. Stable-ts's second VAD probabilities must
 * come from a separately verified detector; never substitute the decoder-input VAD.
 * Diagnostics retain omitted words/segments and any observed overhang. No SRT export.
 */
internal object StudioClassicFasterStableTimeline {
    data class Silence(val start: Double, val end: Double)
    data class Segment(val tokens: List<Int>, val words: List<StudioClassicFasterWordTiming.Word>,
                       val start: Double, val end: Double)
    data class Ordered(val segments: List<Segment>, val omitted: List<Segment>)
    data class Result(val restored: List<Segment>, val ordered: List<Segment>,
                      val adjusted: List<Segment>, val omitted: List<Segment>,
                      val allTextCovered: Boolean, val sourceBoundariesValid: Boolean)

    private const val sr=16000L
    private const val vadWindow=512L
    private const val maxSamples=120L*sr
    // Default Japanese Stable-TS profile gets these from its own wrapper/defaults.
    // This punctuation set includes 」 (unlike the earlier faster-whisper grouping).
    private const val stableAppend="\"'.。,，!！?？:：”)]}、」"
    private fun round(value: Double, places: Int): Double {
        require(value.isFinite())
        if(value==0.0)return value
        val r=BigDecimal(value).setScale(places,RoundingMode.HALF_EVEN).toDouble()
        return if(r==0.0&&value<0.0)-0.0 else r
    }

    /** Exact model-free mask2timing geometry for stable-ts compute_vad_probs (no extra sentinel).
     * Speech probabilities are per 512 source samples, final incomplete frame zero-padded
     * by the separate detector. Equality at threshold is speech; silence mask is p < threshold.
     */
    fun maskTimings(samples: Long, probabilities: FloatArray, threshold: Double=.25,
                    checkCancelled: () -> Unit = {}): List<Silence> {
        checkCancelled()
        require(samples in 0..maxSamples && threshold.isFinite()&&threshold in 0.0..1.0 &&
            probabilities.size.toLong()==(samples+vadWindow-1)/vadWindow &&
            probabilities.all{it.isFinite()&&it in 0f..1f})
        val maxEnd=round(samples/sr.toDouble(),3)
        val unit=vadWindow/sr.toDouble()
        val out=mutableListOf<Silence>()
        var from=-1
        for(i in 0..probabilities.size){
            checkCancelled()
            val silent=i<probabilities.size&&probabilities[i].toDouble()<threshold
            if(silent&&from<0)from=i
            if(!silent&&from>=0){
                val start=from*unit
                val end=minOf(i*unit,maxEnd)
                if(start<end)out+=Silence(start,end)
                from=-1
            }
        }
        return out
    }

    /** Diagnostic form of Faster-Whisper SpeechTimestampsMap.restore_speech_timestamps.
     * Both word endpoints use the midpoint chunk (does not absorb intervening silence).
     * The original reference can map rounded timestamps past the true source. Preserve
     * that observed value here; process() marks source bounds invalid rather than clamping.
     */
    fun restore(input: List<Segment>, spans: List<StudioClassicSpeechMap.Span>, sourceSamples: Long,
                checkCancelled: () -> Unit = {}): List<Segment> {
        checkCancelled()
        require(sourceSamples in 0..maxSamples)
        if(input.isEmpty())return emptyList()
        require(spans.isNotEmpty()&&spans.size<=4096)
        val ends=LongArray(spans.size)
        val offsets=LongArray(spans.size)
        var prev=0L;var total=0L
        spans.forEachIndexed { i,s->
            checkCancelled()
            require(s.start>=prev&&s.end>s.start&&s.end<=sourceSamples)
            offsets[i]=s.start-total
            total=Math.addExact(total,s.end-s.start)
            ends[i]=total
            prev=s.end
        }
        fun chunk(t: Double,isEnd:Boolean=false): Int {
            require(t.isFinite()&&t in -1000000.0..1000000.0)
            val n=(t*sr).toLong()
            val at=ends.binarySearch(n)
            return if(at>=0&&isEnd)at else minOf(if(at>=0)at+1 else -at-1,ends.lastIndex)
        }
        fun mapped(t:Double,i:Int)=round(offsets[i]/sr.toDouble()+t,2)
        return input.map { s->
            checkCancelled()
            require(s.start.isFinite()&&s.end.isFinite()&&s.tokens.all{it in 0..51864})
            if(s.words.isEmpty())s.copy(start=mapped(s.start,chunk(s.start)),end=mapped(s.end,chunk(s.end,true)))
            else {
                val words=s.words.map { w->
                    checkCancelled()
                    require(w.text.isNotEmpty()&&w.start.isFinite()&&w.end.isFinite()&&w.confidence.isFinite())
                    val at=chunk((w.start+w.end)/2)
                    w.copy(start=mapped(w.start,at),end=mapped(w.end,at))
                }
                s.copy(words=words,start=words.first().start,end=words.last().end)
            }
        }
    }

    private interface MutableTiming { var start: Double; var end: Double }
    private class MutableWord(val value: StudioClassicFasterWordTiming.Word): MutableTiming {
        override var start=round(value.start,3)
            set(v){field=round(v,3)}
        override var end=round(value.end,3)
            set(v){field=round(v,3)}
        fun freeze()=value.copy(start=start,end=end)
    }
    private class MutableSegment(val value: Segment): MutableTiming {
        val words=value.words.map(::MutableWord)
        private var rawStart=round(value.start,3)
        private var rawEnd=round(value.end,3)
        override var start:Double
            get()=words.firstOrNull()?.start?:rawStart
            set(v){if(words.isEmpty())rawStart=round(v,3)else words.first().start=v}
        override var end:Double
            get()=words.lastOrNull()?.end?:rawEnd
            set(v){if(words.isEmpty())rawEnd=round(v,3)else words.last().end=v}
        fun freeze()=value.copy(words=words.map{it.freeze()},start=start,end=end)
    }
    /** Pinned stable-ts WhisperResult(force_order=True), then check_sorted and remove_no_word_segments.
     * Mixed segment list follows upstream all_words_or_segments() (all segments, even worded ones);
     * once every segment has words, the individual words form the ordering sequence.
     * Keep omitted segments explicitly; never silently discard their unaccounted text.
     */
    fun forceOrder(input: List<Segment>, checkCancelled: () -> Unit = {}): Ordered {
        checkCancelled()
        val copy=input.map(::MutableSegment)
        val ts:List<MutableTiming> = if(copy.isNotEmpty()&&copy.all{it.words.isNotEmpty()})copy.flatMap{it.words}else copy
        var previous=0.0
        for((i,w) in ts.withIndex()){
            checkCancelled()
            if(w.start<previous)w.start=previous
            if(w.start>w.end){
                if(previous>w.end){
                    w.start=w.end
                    for(j in i-1 downTo 0){
                        checkCancelled()
                        if(ts[j].end>w.end)ts[j].end=w.end
                        if(ts[j].start>w.end)ts[j].start=w.end
                    }
                }else{
                    if(w.start!=previous)w.start=previous
                    else w.end=if(i==ts.lastIndex)w.start else ts[i+1].start
                }
            }
            previous=w.end
        }
        var last=Double.NEGATIVE_INFINITY
        for(w in ts){
            checkCancelled()
            require(w.start>=last&&w.end>=w.start){"Stable-ts force-order left unsorted timestamps."}
            last=w.end
        }
        val frozen=copy.map{it.freeze()}
        return Ordered(frozen.filter{it.words.isNotEmpty()},frozen.filter{it.words.isEmpty()})
    }

    private fun suppress(w: MutableTiming, silence: List<Silence>, minWord:Double, error:Double,
                         keepEnd:Boolean?) {
        if(silence.isEmpty()||w.end-w.start<=minWord)return
        if(keepEnd!=false){
            val startOverlap=silence.firstOrNull{it.start<=w.start&&w.start<it.end&&it.end<=w.end}
            if(startOverlap!=null){
                w.start=minOf(startOverlap.end,round(w.end-minWord,3))
                if(w.end-w.start<=minWord)return
            }
        }
        if(keepEnd!=true){
            val endOverlap=silence.firstOrNull{w.start<=it.start&&it.start<w.end&&w.end<=it.end}
            if(endOverlap!=null){
                w.end=maxOf(endOverlap.start,round(w.start+minWord,3))
                if(w.end-w.start<=minWord)return
            }
        }
        if(error!=0.0){
            val contained=silence.filter{w.start<=it.start&&w.end>=it.end}
            if(contained.size!=1)return
            val s=contained.single()
            val duration=s.end-s.start
            val left=(s.start-w.start)/duration
            val right=(w.end-s.end)/duration
            if(left>error&&right>error)return
            if(keepEnd?: (left<=right))w.start=minOf(s.end,round(w.end-minWord,3))
            else w.end=maxOf(s.start,round(w.start+minWord,3))
        }
    }

    /** Stable-ts per-word silence suppression with supplied absolute non-speech intervals.
     * No detector or model inference here. Default min word duration=.1s and relative error=.1.
     */
    fun adjustSilence(input: List<Segment>, silence: List<Silence>, minWord:Double=.1, error:Double=.1,
                      checkCancelled: () -> Unit = {}): List<Segment> {
        checkCancelled()
        require(minWord.isFinite()&&minWord>0&&error.isFinite()&&error>=0)
        var last=0.0
        for(s in silence){
            checkCancelled()
            require(s.start.isFinite()&&s.end.isFinite()&&s.start>=last&&s.end>s.start)
            last=s.end
        }
        return input.map { s->
            checkCancelled()
            val m=MutableSegment(s)
            if(m.words.isEmpty())suppress(m,silence,minWord,error,true)
            else m.words.forEachIndexed { i,w->
                checkCancelled()
                require(w.value.text.isNotEmpty())
                val keepEnd=!(w.value.text.last() in stableAppend||i==m.words.lastIndex)
                suppress(w,silence,minWord,error,keepEnd)
            }
            m.freeze()
        }
    }

    fun process(input: List<Segment>, spans: List<StudioClassicSpeechMap.Span>, sourceSamples: Long,
                silence: List<Silence>, checkCancelled: () -> Unit = {}): Result {
        val restored=restore(input,spans,sourceSamples,checkCancelled)
        val order=forceOrder(restored,checkCancelled)
        val adjusted=adjustSilence(order.segments,silence,checkCancelled=checkCancelled)
        val expected=input.flatMap{it.tokens.filter{id->id<50257}}
        val complete=expected==adjusted.flatMap{s->s.words.flatMap{it.ids}}
        val limit=sourceSamples/sr.toDouble()
        fun bounds(s:Segment):Boolean = s.start in 0.0..limit&&s.end in s.start..limit&&
            s.words.all{it.start in 0.0..limit&&it.end in it.start..limit}
        val finalWords=adjusted.flatMap{it.words}
        val valid=restored.all(::bounds)&&adjusted.all(::bounds)&&
            finalWords.zipWithNext().all{(a,b)->a.end<=b.start}
        return Result(restored,order.segments,adjusted,order.omitted,complete,valid)
    }
}
