package com.studiosubtitle

import java.io.File

/**
 * Explicit bounded diagnostic-only QA chain, never a production Faster preset.
 * Preserves native raw/deferred token hypotheses and source-timeline diagnostics.
 * Upstream Japanese dialogue phases 2.5 and 6 remain unimplemented; export is
 * always false, even when every preceding coverage/boundary check passes.
 */
internal object StudioClassicFasterQa {
    enum class Gate { NO_SPEECH_PLAN, DEFERRED_RAW_TEXT, UNSAFE_TIMELINE, MISSING_JAPANESE_MERGE_PHASES }
    class SourceQa internal constructor(val sourceSamples:Long,val plan:StudioClassicFasterPlan.Plan,
        val raw:StudioClassicFasterNative.RawQa?, private val pcm:FloatArray){
        internal fun read(offset:Long,count:Int):FloatArray {
            require(offset>=0&&count>=0&&offset<=pcm.size&&count.toLong()<=pcm.size-offset)
            return pcm.copyOfRange(offset.toInt(),offset.toInt()+count)
        }
    }
    data class Diagnostic(val source:SourceQa,val gate:Gate,
        val sourceTimeline:StudioClassicFasterStableTimeline.Result?=null,
        val rawRegroup:StudioClassicFasterRegroup.Result?=null,
        val japanesePrefix:StudioClassicFasterJapaneseDialogue.Prefix?=null){
        val subtitleExportAllowed get()=false
    }
    /** Read original source once: both VADs and every decoder window use this same bounded snapshot. */
    fun decodeSourceQa(sourceSamples:Long,read:(Long,Int)->FloatArray,firstVad:File,largeV2:File,
                       checkCancelled:()->Unit={}):SourceQa {
        checkCancelled()
        require(sourceSamples in 1..StudioClassicFasterPlan.maxQaSamples)
        val pcm=FloatArray(sourceSamples.toInt())
        var offset=0
        while(offset<pcm.size){
            checkCancelled()
            val n=minOf(32768,pcm.size-offset)
            val part=read(offset.toLong(),n)
            require(part.size==n&&part.all{it.isFinite()&&it in -1f..1f}){"Invalid or incomplete original QA audio."}
            part.copyInto(pcm,offset);offset+=n
        }
        val stableRead:(Long,Int)->FloatArray={at,n->pcm.copyOfRange(at.toInt(),at.toInt()+n)}
        val plan=StudioClassicFasterPlan.scan(sourceSamples, {consume->
            StudioSileroV6Ort.scan(firstVad,sourceSamples,stableRead,checkCancelled=checkCancelled,consume=consume)
        },checkCancelled)
        checkCancelled()
        if(plan.windows.isEmpty())return SourceQa(sourceSamples,plan,null,pcm)
        require(plan.windows.size<=8){"Faster QA needs a single bounded batch; no audio was truncated."}
        val packed=plan.windows.map{w->
            checkCancelled()
            StudioClassicFasterNative.Prepared(StudioClassicFasterPacket.Geometry(w.offsetSamples,w.sampleCount),
                w.materialize(stableRead,checkCancelled))
        }
        val raw=StudioClassicFasterNative.decodeVerified(largeV2,packed,checkCancelled)
        checkCancelled()
        return SourceQa(sourceSamples,plan,raw,pcm)
    }

    fun finishSourceQa(source:SourceQa,secondSilero:File,checkCancelled:()->Unit={}):Diagnostic =
        finishSourceQa(source,{secondSilero},checkCancelled)
    /** Do not prepare/download the second detector on an empty/deferred raw hypothesis. */
    fun finishSourceQa(source:SourceQa,secondSilero:()->File,checkCancelled:()->Unit={}):Diagnostic =
        finishIndependent(source,{
            StudioStableSileroOrt.scan(secondSilero(),source.sourceSamples,source::read,checkCancelled)
        },checkCancelled)

    /** For QA tests only, accepts diagnostics from the preceding verified batch. */
    internal fun finishIndependent(source:SourceQa,sourceProbabilities:()->FloatArray,checkCancelled:()->Unit={}):Diagnostic =
        finishIndependentWithThreshold(source,sourceProbabilities,.25,checkCancelled)

    /** Separate Fast scene sensitivity only. Historic Faster still uses .25. */
    internal fun finishIndependentWithThreshold(source:SourceQa,sourceProbabilities:()->FloatArray,
        threshold:Double,checkCancelled:()->Unit={}):Diagnostic{
        checkCancelled()
        val plan=source.plan
        val raw=source.raw
        require(source.sourceSamples in 1..StudioClassicFasterPlan.maxQaSamples)
        if(plan.windows.isEmpty()){
            require(raw==null&&plan.retainedSamples==0L)
            return Diagnostic(source,Gate.NO_SPEECH_PLAN)
        }
        require(raw!=null)
        val geometry=plan.windows.map{StudioClassicFasterPacket.Geometry(it.offsetSamples,it.sampleCount)}
        StudioClassicFasterPacket.validateGeometry(geometry,checkCancelled)
        require(raw.packet.rows.map{it.geometry}==geometry&&plan.retainedSamples==geometry.sumOf{it.sampleCount.toLong()})
        val committed=raw.packet.rows.flatMap{it.input.text}
        require(raw.compacted.flatMap{s->s.words.flatMap{it.ids}}==committed &&
            raw.compacted.map{it.raw}==raw.packet.rows.flatMap{it.input.segments}){"Raw Faster diagnostic lost committed IDs."}
        // Deferred raw tokens are retained. Do not run source-time subtitle stages
        // on a partial raw hypothesis or silently remove unfinished text.
        if(!raw.packet.allCommitted)return Diagnostic(source,Gate.DEFERRED_RAW_TEXT)
        val spans=plan.windows.flatMap{it.ranges}.map{StudioClassicSpeechMap.Span(it.start,it.end)}
        require(spans.isNotEmpty()&&spans.sumOf{it.end-it.start}==plan.retainedSamples)
        val input=raw.compacted.map{StudioClassicFasterStableTimeline.Segment(it.raw.tokens,it.words,it.start,it.end)}
        val silence=StudioClassicFasterStableTimeline.maskTimings(source.sourceSamples,sourceProbabilities(),threshold,checkCancelled)
        val timeline=StudioClassicFasterStableTimeline.process(input,spans,source.sourceSamples,silence,checkCancelled)
        if(!timeline.allTextCovered||!timeline.sourceBoundariesValid)return Diagnostic(source,Gate.UNSAFE_TIMELINE,timeline)
        val grouped=StudioClassicFasterRegroup.apply(timeline,source.sourceSamples,checkCancelled)
        if(!grouped.complete||!grouped.sourceBoundariesValid)return Diagnostic(source,Gate.UNSAFE_TIMELINE,timeline,grouped)
        val prefix=StudioClassicFasterJapaneseDialogue.prefix(grouped,source.sourceSamples,checkCancelled)
        if(!prefix.rawCoverageValid||!prefix.sourceBoundariesValid)return Diagnostic(source,Gate.UNSAFE_TIMELINE,timeline,grouped,prefix)
        // Deliberately do not route to independent phase 3–5, formatter or final CJK
        // sanitation: the genuine intervening upstream merge errors are unresolved.
        return Diagnostic(source,Gate.MISSING_JAPANESE_MERGE_PHASES,timeline,grouped,prefix)
    }
}
