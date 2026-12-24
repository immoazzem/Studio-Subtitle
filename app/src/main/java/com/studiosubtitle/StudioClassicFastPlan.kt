package com.studiosubtitle

import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Bounded Classic Fast input/dispatch QA for pinned WhisperJAV v1.10.4.
 * Fast is StableTSASR(turbo_mode=true) PER Semantic scene; Faster runs once
 * on the complete recording. No Balanced sequential ASR or silent preset fallback.
 *
 * The existing Faster raw decoder implements Stable-TS BALANCED sensitivity;
 * the CLI's default AGGRESSIVE and the conservative raw decode remain gated.
 * This object is not a normal app preset, and never writes subtitles.
 */
internal object StudioClassicFastPlan {
    private const val rate=16_000L
    private const val maxScenes=32
    enum class Sensitivity { CONSERVATIVE, BALANCED, AGGRESSIVE }
    // whisperjav/main.py --sensitivity, not the StableTSOptions class defaults.
    val defaultSensitivity=Sensitivity.AGGRESSIVE
    data class Profile(val minSceneSeconds:Double,val maxSceneSeconds:Double,
        val snapSeconds:Double,val clusterThreshold:Double,val model:String,val beamSize:Int,
        val patience:Double,val suppressBlank:Boolean,val stableSilenceThreshold:Double,val batchSize:Int,
        val rawDecodeVerifiedProfile:Boolean,val bestOf:Int,val temperature:List<Double>,
        val compressionRatioThreshold:Double,val logprobThreshold:Double,val logprobMargin:Double,
        val noSpeechThreshold:Double,val conditionOnPreviousText:Boolean,val suppressTokensPolicy:String,
        val wordTimestamps:Boolean=true,val vad:Boolean=true,val regroup:Boolean=true,val language:String="ja",
        val task:String="transcribe")
    fun profile(s:Sensitivity):Profile=when(s){
        Sensitivity.CONSERVATIVE->Profile(30.0,420.0,6.0,22.0,"large-v2",1,1.5,true,.35,8,false,1,listOf(0.0),2.4,-1.0,.1,.74,false,"default")
        Sensitivity.BALANCED->Profile(20.0,420.0,6.0,22.0,"large-v2",2,2.0,true,.25,8,true,1,listOf(0.0),2.4,-1.2,.2,.5,false,"default")
        Sensitivity.AGGRESSIVE->Profile(10.0,180.0,6.0,22.0,"large-v2",5,2.5,false,.1,8,false,3,listOf(0.0),2.6,-2.0,0.0,.60,true,"empty")
    }
    data class Slice(val index:Int,val asrOffsetSeconds:Double,val asrEndSeconds:Double,
        val startSample:Long,val endSample:Long){
        val sampleCount get()=endSample-startSample
    }
    data class PlannedScene(val slice:Slice,val decoder:StudioClassicFasterPlan.Plan)
    class Prepared internal constructor(val sourceSamples:Long,val sensitivity:Sensitivity,
        val scenes:List<PlannedScene>, private val pcm:FloatArray){
        private fun read(index:Int,at:Long,n:Int):FloatArray=
            readSlice(pcm,scenes[index].slice,at,n)
        fun materialize(index:Int,window:StudioClassicFasterPlan.Window,checkCancelled:()->Unit={}):FloatArray{
            val scene=scenes[index]
            require(window in scene.decoder.windows)
            return window.materialize({at,n->read(index,at,n)},checkCancelled)
        }
        /** The same frozen padded scene, including all original silence. */
        internal fun scenePcm(index:Int):FloatArray=read(index,0L,scenes[index].slice.sampleCount.toInt())
        val retainedSamples get()=scenes.sumOf{it.decoder.retainedSamples}
        val windowCount get()=scenes.sumOf{it.decoder.windows.size}
        val batchCount get()=scenes.sumOf{it.decoder.batches.size}
    }
    data class RawScene<T:Any>(val slice:Slice,val raw:T?){
        // Scene-local timing; add the exact rounded offset only AFTER completing
        // this scene's source restoration, stable-ts silence/regroup and dialogue.
        val subtitleExportAllowed get()=false
    }

    private fun roundMillis(v:Double):Double =
        BigDecimal(v).setScale(3,RoundingMode.HALF_EVEN).toDouble()

    /** Actual vendored Segment.to_dict rounds the padded timestamps BEFORE the
     * adapter multiplies by sample rate and truncates. Do not reuse the Chronos
     * unrounded range helper, or derive the stitching offset from sample index.
     * Padded scene overlap is preserved and the declared end may overrun EOF;
     * only the physical extracted sample range is clamped.
     */
    private fun slices(samples:Long,scenes:List<StudioSemanticScenes.Scene>,checkCancelled:()->Unit):List<Slice>{
        require(samples in 1..StudioClassicFasterPlan.maxQaSamples)
        require(scenes.size in 1..maxScenes){"Fast QA scene count is outside the bounded diagnostic."}
        val duration=samples/rate.toDouble()
        var prevEnd=0.0
        return scenes.mapIndexed { index,scene->
            checkCancelled()
            require(scene.startSec.isFinite()&&scene.endSec.isFinite()&&scene.startPadSec.isFinite()&&scene.endPadSec.isFinite()&&
                scene.startSec>=0.0&&scene.endSec>scene.startSec&&scene.endSec<=duration+.001&&
                kotlin.math.abs(scene.startSec-prevEnd)<=.001&&scene.startPadSec in 0.0..0.35&&scene.endPadSec in 0.0..0.35){
                "Invalid or incomplete Semantic scene geometry; no Fast audio was trimmed."
            }
            if(index==0)require(scene.startPadSec==0.0)
            prevEnd=scene.endSec
            if(index==scenes.lastIndex)require(kotlin.math.abs(prevEnd-duration)<=.001)
            val offset=roundMillis(maxOf(0.0,scene.startSec-scene.startPadSec))
            val end=roundMillis(scene.endSec+scene.endPadSec)
            require(end>offset)
            val from=(offset*rate).toLong().coerceAtLeast(0L)
            val until=(end*rate).toLong().coerceAtMost(samples)
            require(from<until){"Semantic scene has no usable PCM; no Fast audio was silently omitted."}
            Slice(index,offset,end,from,until)
        }
    }

    fun detectSemantic(samples:Long,read:(Long,Int)->FloatArray,s:Sensitivity=defaultSensitivity,
                       checkCancelled:()->Unit={}):List<Slice>{
        require(samples in 1..StudioClassicFasterPlan.maxQaSamples)
        val p=profile(s)
        return slices(samples,semantic(samples,read,p,checkCancelled),checkCancelled)
    }
    private fun semantic(samples:Long,read:(Long,Int)->FloatArray,p:Profile,checkCancelled:()->Unit):
        List<StudioSemanticScenes.Scene> {
        // These uniform settings are the existing pinned native Semantic
        // module's defaults (22 threshold, 6 second snap), not adjustable here.
        check(p.clusterThreshold==22.0&&p.snapSeconds==6.0)
        return StudioSemanticScenes.detect(samples,read,minimum=p.minSceneSeconds,maximum=p.maxSceneSeconds,
            checkCancelled=checkCancelled)
    }
    private fun readSlice(pcm:FloatArray,slice:Slice,at:Long,n:Int):FloatArray{
        require(at>=0&&n>=0&&at<=slice.sampleCount&&n.toLong()<=slice.sampleCount-at)
        val from=slice.startSample+at
        return pcm.copyOfRange(from.toInt(),(from+n).toInt())
    }

    /** Actual input route: one frozen bounded PCM snapshot, Semantic detection,
     * then a fresh pinned ONNX Silero/inner-Faster packing pass for EVERY scene.
     * No ASR model is downloaded; no decoder call happens here. */
    fun prepare(samples:Long,read:(Long,Int)->FloatArray,firstVad:File,
                sensitivity:Sensitivity=defaultSensitivity,checkCancelled:()->Unit={}):Prepared =
        prepareWith(samples,read,sensitivity,checkCancelled,
            detect={n,r,p->semantic(n,r,p,checkCancelled)},
            scan={slice,sceneRead,consume->
                StudioSileroV6Ort.scan(firstVad,slice.sampleCount,sceneRead,checkCancelled=checkCancelled,consume=consume)
            })

    internal fun prepareWith(samples:Long,read:(Long,Int)->FloatArray,s:Sensitivity,
        checkCancelled:()->Unit={},
        detect:(Long,(Long,Int)->FloatArray,Profile)->List<StudioSemanticScenes.Scene>,
        scan:(Slice,(Long,Int)->FloatArray,(Long,FloatArray)->Unit)->Unit):Prepared{
        checkCancelled()
        require(samples in 1..StudioClassicFasterPlan.maxQaSamples){"Fast input QA accepts clips up to 2 minutes. Audio was not trimmed."}
        val snapshot=FloatArray(samples.toInt())
        var offset=0
        while(offset<snapshot.size){
            checkCancelled()
            val n=minOf(32768,snapshot.size-offset)
            val block=read(offset.toLong(),n)
            require(block.size==n&&block.all{it.isFinite()&&it in -1f..1f}){"Invalid Fast source PCM."}
            block.copyInto(snapshot,offset);offset+=n
        }
        val stableRead:(Long,Int)->FloatArray={at,n->
            require(at>=0&&n>=0&&at<=samples&&n.toLong()<=samples-at)
            snapshot.copyOfRange(at.toInt(),at.toInt()+n)
        }
        val ranges=slices(samples,detect(samples,stableRead,profile(s)),checkCancelled)
        val plans=ranges.map { slice->
            checkCancelled()
            val localRead:(Long,Int)->FloatArray={at,n->
                checkCancelled();readSlice(snapshot,slice,at,n)
            }
            val plan=StudioClassicFasterPlan.scan(slice.sampleCount,{consume->scan(slice,localRead,consume)},checkCancelled)
            require(plan.windows.size<=8){"Fast QA needs one bounded batch per scene; no audio was truncated."}
            PlannedScene(slice,plan)
        }
        checkCancelled()
        return Prepared(samples,s,plans,snapshot)
    }

    /** Actual QA-only native dispatch, existing exact verified large-v2 cache.
     * Per-scene invocation resets all decoder/VAD state just like Fast; current
     * bridge reloads the native model between scenes (not a desktop performance
     * claim). No download/fallback. No timing or subtitle export from these rows.
     */
    fun decodeRawQa(prepared:Prepared,largeV2:File,checkCancelled:()->Unit={}):
        List<RawScene<StudioClassicFasterNative.RawQa>> =
        runBalancedOnly(prepared,checkCancelled){_,windows->
            StudioClassicFasterNative.decodeVerified(largeV2,windows,checkCancelled)
        }

    internal fun <T:Any> runBalancedOnly(prepared:Prepared,checkCancelled:()->Unit={},
        dispatch:(PlannedScene,List<StudioClassicFasterNative.Prepared>)->T):List<RawScene<T>>{
        checkCancelled()
        check(prepared.sensitivity==Sensitivity.BALANCED&&profile(prepared.sensitivity).rawDecodeVerifiedProfile){
            "Only explicit Fast balanced sensitivity has a compatible verified raw decoder profile. No other sensitivity was substituted."
        }
        return prepared.scenes.map { scene->
            checkCancelled()
            if(scene.decoder.windows.isEmpty())RawScene(scene.slice,null)
            else{
                val windows=scene.decoder.windows.map{w->
                    checkCancelled()
                    StudioClassicFasterNative.Prepared(StudioClassicFasterPacket.Geometry(w.offsetSamples,w.sampleCount),
                        prepared.materialize(scene.slice.index,w,checkCancelled))
                }
                val raw=dispatch(scene,windows)
                checkCancelled()
                RawScene(scene.slice,raw)
            }
        }
    }

    /** New verified sensitivity route remains separate from the historic
     * balanced-only dispatch and from whole-recording Faster. Each raw
     * diagnostic carries its actual profile, and no scene emits subtitles.
     * This is not yet called by the input-only debug card.
     */
    fun decodeRawSensitivityQa(prepared:Prepared,largeV2:File,checkCancelled:()->Unit={}):
        List<RawScene<StudioClassicFasterNative.SensitivityRawQa>> =
        runSensitivityQa(prepared,checkCancelled){s,_,windows->
            StudioClassicFasterNative.decodeSensitivityVerified(largeV2,windows,s,checkCancelled)
        }

    internal fun <T:Any> runSensitivityQa(prepared:Prepared,checkCancelled:()->Unit={},
        dispatch:(StudioClassicFasterNative.RawSensitivity,PlannedScene,List<StudioClassicFasterNative.Prepared>)->T):
        List<RawScene<T>>{
        checkCancelled()
        val selected=when(prepared.sensitivity){
            Sensitivity.CONSERVATIVE->StudioClassicFasterNative.RawSensitivity.CONSERVATIVE
            Sensitivity.BALANCED->StudioClassicFasterNative.RawSensitivity.BALANCED
            Sensitivity.AGGRESSIVE->StudioClassicFasterNative.RawSensitivity.AGGRESSIVE
        }
        return prepared.scenes.map{scene->
            checkCancelled()
            if(scene.decoder.windows.isEmpty())RawScene(scene.slice,null)
            else{
                val windows=scene.decoder.windows.map{w->
                    checkCancelled()
                    StudioClassicFasterNative.Prepared(StudioClassicFasterPacket.Geometry(w.offsetSamples,w.sampleCount),
                        prepared.materialize(scene.slice.index,w,checkCancelled))
                }
                val raw=dispatch(selected,scene,windows)
                checkCancelled()
                RawScene(scene.slice,raw)
            }
        }
    }
}
