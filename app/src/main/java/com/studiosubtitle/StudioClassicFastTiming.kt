package com.studiosubtitle

import java.io.File

/**
 * Classic Fast scene-local source-time QA, never a production preset/export.
 * Uses the same immutable scene PCM that created the native decoder windows;
 * the second Stable-ts detector is independent and restarted per scene.
 * All three profiles use their pinned own silence threshold. The historical
 * offset diagnostic is pre-dialogue: no repaired/omitted row is a subtitle.
 */
internal object StudioClassicFastTiming {
    data class Scene(val slice:StudioClassicFastPlan.Slice,val diagnostic:StudioClassicFasterQa.Diagnostic,
                     val silence:List<StudioClassicFasterStableTimeline.Silence>)
    data class Result(val sourceSamples:Long,val sensitivity:StudioClassicFastPlan.Sensitivity,val scenes:List<Scene>,
                      val historicalOffsetDiagnostic:Stitch){
        val subtitleExportAllowed get()=false
    }
    data class LocalCue(val index:Int,val startMillis:Long,val endMillis:Long,val text:String)
    data class LocalScene(val slice:StudioClassicFastPlan.Slice,val cues:List<LocalCue>,
                          val priorCoverageValid:Boolean,val priorBoundsValid:Boolean)
    data class OffsetRow(val sceneIndex:Int,val cue:LocalCue,val startMillis:Long,val endMillis:Long,
                         val repairedEnd:Boolean,val wouldCompose:Boolean,val inSourceBounds:Boolean){
        val text get()=cue.text
    }
    data class Stitch(val rows:List<OffsetRow>,val priorGeometryValid:Boolean){
        val subtitleExportAllowed get()=false
    }

    private fun rawSensitivity(s:StudioClassicFastPlan.Sensitivity)=when(s){
        StudioClassicFastPlan.Sensitivity.CONSERVATIVE->StudioClassicFasterNative.RawSensitivity.CONSERVATIVE
        StudioClassicFastPlan.Sensitivity.BALANCED->StudioClassicFasterNative.RawSensitivity.BALANCED
        StudioClassicFastPlan.Sensitivity.AGGRESSIVE->StudioClassicFasterNative.RawSensitivity.AGGRESSIVE
    }

    /** Validate the complete ordered scene/raw binding before ANY second model call.
     * Preserve local silence/no-speech rows and native raw bytes separately.
     */
    internal fun sources(prepared:StudioClassicFastPlan.Prepared,
        rawScenes:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,
        checkCancelled:()->Unit={}):List<Pair<StudioClassicFastPlan.Slice,StudioClassicFasterQa.SourceQa>>{
        checkCancelled()
        require(rawScenes.map{it.slice}==prepared.scenes.map{it.slice}){"Fast raw scene binding differs."}
        val selected=rawSensitivity(prepared.sensitivity)
        return prepared.scenes.zip(rawScenes).map{(scene,row)->
            checkCancelled()
            val raw=row.raw?.also{require(it.sensitivity==selected){"Fast raw sensitivity differs."}}?.raw
            val geometry=scene.decoder.windows.map{StudioClassicFasterPacket.Geometry(it.offsetSamples,it.sampleCount)}
            if(geometry.isEmpty())require(raw==null&&scene.decoder.retainedSamples==0L)
            else{
                requireNotNull(raw)
                StudioClassicFasterPacket.validateGeometry(geometry,checkCancelled)
                require(raw.packet.rows.map{it.geometry}==geometry&&scene.decoder.retainedSamples==geometry.sumOf{it.sampleCount.toLong()})
                require(raw.compacted.flatMap{s->s.words.flatMap{it.ids}}==raw.packet.rows.flatMap{it.input.text}&&
                    raw.compacted.map{it.raw}==raw.packet.rows.flatMap{it.input.segments}&&
                    raw.hypotheses.size==geometry.size){"Fast raw packet text/geometry differs."}
            }
            scene.slice to StudioClassicFasterQa.SourceQa(scene.slice.sampleCount,scene.decoder,raw,prepared.scenePcm(scene.slice.index))
        }
    }

    fun finish(prepared:StudioClassicFastPlan.Prepared,
        rawScenes:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,
        secondSilero:()->File,checkCancelled:()->Unit={}):Result =
        finishIndependent(prepared,rawScenes,{slice,read->
            StudioStableSileroOrt.scan(secondSilero(),slice.sampleCount,read,checkCancelled)
        },checkCancelled)

    internal fun finishIndependent(prepared:StudioClassicFastPlan.Prepared,
        rawScenes:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,
        scan:(StudioClassicFastPlan.Slice,(Long,Int)->FloatArray)->FloatArray,
        checkCancelled:()->Unit={}):Result {
        val input=sources(prepared,rawScenes,checkCancelled)
        val threshold=StudioClassicFastPlan.profile(prepared.sensitivity).stableSilenceThreshold
        val result=input.map{(slice,source)->
            checkCancelled()
            var silence=emptyList<StudioClassicFasterStableTimeline.Silence>()
            val d=StudioClassicFasterQa.finishIndependentWithThreshold(source,{
                val probabilities=scan(slice,source::read)
                silence=StudioClassicFasterStableTimeline.maskTimings(slice.sampleCount,probabilities,threshold,checkCancelled)
                probabilities
            },threshold,checkCancelled)
            Scene(slice,d,silence)
        }
        // This is only pre-dialogue timestamp inspection, never actual scene SRT.
        // The Japanese prefix is retained but defective merge phases remain gated.
        val local=result.map{scene->
            val d=scene.diagnostic
            val silent=d.gate==StudioClassicFasterQa.Gate.NO_SPEECH_PLAN
            val cues=d.rawRegroup?.cues.orEmpty().mapIndexed{i,c->
                LocalCue(i,millis(c.start),millis(c.end),c.text)
            }
            LocalScene(scene.slice,cues,silent||d.rawRegroup?.complete==true,
                silent||d.rawRegroup?.sourceBoundariesValid==true)
        }
        val stitched=stitchIndependent(local,prepared.sourceSamples,checkCancelled)
        checkCancelled()
        return Result(prepared.sourceSamples,prepared.sensitivity,result,stitched)
    }
    private fun millis(t:Double):Long{
        require(t.isFinite()&&t in -1000.0..1000.0)
        val n=Math.rint(t*1000).toLong()
        require(n/1000.0==t){"Historical stitch timestamp is not exact milliseconds."}
        return n
    }
    private fun pySpace(c:Char):Boolean=c in '\u0009'..'\u000d'||c in '\u001c'..'\u0020'||
        c=='\u0085'||c=='\u00a0'||c=='\u1680'||c in '\u2000'..'\u200a'||
        c=='\u2028'||c=='\u2029'||c=='\u202f'||c=='\u205f'||c=='\u3000'

    /** Historical SRTStitcher timestamp arithmetic only, independent of the
     * pre-dialogue source above. Offsets originate in the rounded Semantic scene
     * adapter (NOT truncated sample/rate); milliseconds stay exact. The pinned
     * stitcher sorts input files by offset and srt.compose sorts by (start,end,
     * global index). Padded scene overlap is expected, not silently deduplicated.
     * Record the old +100 ms repair/compose omission, but never authorize it.
     */
    fun stitchIndependent(scenes:List<LocalScene>,sourceSamples:Long,checkCancelled:()->Unit={}):Stitch {
        checkCancelled()
        require(sourceSamples in 1..StudioClassicFasterPlan.maxQaSamples&&scenes.size<=32&&
            scenes.map{it.slice.index}.toSet().size==scenes.size)
        require(scenes.sumOf{it.cues.size}<=32*1792)
        val unsorted=mutableListOf<OffsetRow>()
        for(scene in scenes.sortedBy{it.slice.asrOffsetSeconds}){
            checkCancelled()
            val s=scene.slice
            val offset=millis(s.asrOffsetSeconds)
            require(offset>=0&&s.index in 0..31&&millis(s.asrEndSeconds)>offset&&
                s.startSample==(s.asrOffsetSeconds*16000).toLong()&&
                s.endSample==(s.asrEndSeconds*16000).toLong().coerceAtMost(sourceSamples)&&s.startSample in 0 until s.endSample)
            require(scene.cues.map{it.index}==scene.cues.indices.toList())
            for(cue in scene.cues){
                checkCancelled()
                require(cue.startMillis in -1_000_000..1_000_000&&cue.endMillis in -1_000_000..1_000_000)
                val start=offset+cue.startMillis
                val rawEnd=offset+cue.endMillis
                val repaired=rawEnd<=start
                val end=if(repaired)start+100 else rawEnd
                val localInBounds=cue.startMillis>=0&&cue.endMillis>=cue.startMillis&&cue.endMillis*16<=s.sampleCount
                val inBounds=localInBounds&&start>=0&&end>start&&end*16<=sourceSamples
                val wouldCompose=start>=0&&start<end&&cue.text.any{!pySpace(it)}
                unsorted+=OffsetRow(s.index,cue,start,end,repaired,wouldCompose,inBounds)
            }
        }
        // Kotlin stable sort preserves assigned global index on exact ties.
        val sorted=unsorted.sortedWith(compareBy<OffsetRow>{it.startMillis}.thenBy{it.endMillis})
        checkCancelled()
        return Stitch(sorted,scenes.all{it.priorCoverageValid&&it.priorBoundsValid}&&
            sorted.all{it.inSourceBounds&&it.wouldCompose&&!it.repairedEnd})
    }
}
