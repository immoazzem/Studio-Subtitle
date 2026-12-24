package com.studiosubtitle

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Classic Fidelity input QA: pinned WhisperJAV v1.10.4 uses the official
 * OpenAI Whisper (large-v2 .pt) and FireRedVAD offline DFSMN (not CT2,
 * Silero, or the existing GGUF model). This ports the official 0.0.2
 * frame decisions, asymmetric pads, grouping and exact WhisperPro source
 * PCM slices. No recognizer is dispatched; raw probabilities are supplied
 * through a strictly bounded QA seam; StudioFidelityFireRedFeatures is the isolated native frontend candidate.
 * FireRedVAD upstream Copyright 2026 Xiaohongshu (Kaituo Xu, Wenpeng Li,
 * Kai Huang, Kun Liu), Apache-2.0; WhisperJAV source MIT. See tools/classic-fidelity-qa/.
 * Modified Kotlin QA implementation, no model weights embedded.
 */
internal object StudioClassicFidelityPlan {
    private const val rate=16000L
    const val maxQaSamples=120L*rate
    private const val frameLength=400L
    private const val frameShift=160L
    private const val frameSeconds=.010
    private const val lengthSeconds=.025
    const val openAiLargeV2Sha="81f7c96c852ee8fc832187b0132e569d6c3065a3252ed18e56effd0b6a73e524"
    enum class Sensitivity { CONSERVATIVE,BALANCED,AGGRESSIVE }
    val defaultSensitivity=Sensitivity.AGGRESSIVE
    data class Profile(
        val threshold:Double,val minSpeechFrames:Int,val minSilenceFrames:Int,val maxSpeechFrames:Int,
        val endPadMs:Int,val maxGroupSeconds:Double,val patience:Double,val compressionRatioThreshold:Double,
        val noSpeechThreshold:Double,
        val sceneMinSeconds:Double=28.0,val sceneMaxSeconds:Double=240.0,
        val smoothWindow:Int=5,val startPadMs:Int=50,val gapSeconds:Double=1.0,val minGroupSeconds:Double=0.0,
        val engine:String="openai_whisper",val segmenter:String="firered-vad",val modelName:String="large-v2",
        val beamSize:Int=2,val bestOf:Int=2,val temperature:List<Double> = listOf(0.0),
        val logprobThreshold:Double=-1.0,val logprobMargin:Double=0.0,
        val previousText:Boolean=false,val wordTimestamps:Boolean=true,val fp16Requested:Boolean=true,
        val postModelFilter:Boolean=true,val language:String="ja",val task:String="transcribe",
        val maxInitialTimestamp:Double=0.0,val suppressBlank:Boolean=true,val dropNonverbal:Boolean=false,val useGpuVad:Boolean=false
    ){val asrImplemented get()=false}
    fun profile(s:Sensitivity):Profile=when(s){
        Sensitivity.CONSERVATIVE->Profile(.5,25,25,700,250,7.0,1.0,2.2,.54)
        Sensitivity.BALANCED->Profile(.4,20,20,600,150,6.0,1.2,2.4,.71)
        Sensitivity.AGGRESSIVE->Profile(.3,15,15,500,100,5.0,1.0,2.2,.72)
    }
    fun frameCount(samples:Long):Int{
        require(samples in 0..maxQaSamples)
        return if(samples<frameLength)0 else ((samples-frameLength)/frameShift+1).toInt()
    }
    data class RawTimestamp(val startSeconds:Double,val endSeconds:Double)
    data class Segment(val startSeconds:Double,val endSeconds:Double,val startSample:Long,val endSample:Long,
                       val raw:RawTimestamp,val confidence:Float)
    data class Group internal constructor(val segments:List<Segment>,val asrOffsetSeconds:Double,val asrEndSeconds:Double,
                                         val startSample:Long,val endSample:Long){
        val sampleCount get()=endSample-startSample
        /** Exact geometry of OpenAI Whisper.transcribe() for these short groups:
         * STFT on group +30s right padding, discard final STFT frame, crop
         * content MEL then pad encoder MEL with zeros. NOT Fast packed PCM/MEL.
         * No numerical MEL or ASR implementation is claimed by this geometry.
         */
        val contentMelFrames get()=sampleCount/160L
        val paddedMelFrames get()=contentMelFrames+3000L
        val encoderMelFrames get()=3000
        fun materialize(read:(Long,Int)->FloatArray,checkCancelled:()->Unit={}):FloatArray{
            checkCancelled()
            require(sampleCount in 1..maxQaSamples)
            // Important: one continuous original scene interval, including gaps;
            // never concatenate only the speech regions as the Fast pipeline does.
            val out=FloatArray(sampleCount.toInt());var offset=0
            while(offset<out.size){
                checkCancelled()
                val n=minOf(32768,out.size-offset);val block=read(startSample+offset,n)
                require(block.size==n&&block.all{it.isFinite()&&it in -1f..1f})
                block.copyInto(out,offset);offset+=n
            }
            checkCancelled()
            return out
        }
    }
    data class VadPlan(val sourceSamples:Long,val sensitivity:Sensitivity,val decisions:BooleanArray,
                       val raw:List<RawTimestamp>,val segments:List<Segment>,val groups:List<Group>){
        val asrReady get()=false
        val subtitleExportAllowed get()=false
    }
    private fun roundMillis(v:Double)=BigDecimal(v).setScale(3,RoundingMode.HALF_EVEN).toDouble()
    private fun timestamps(decisions:BooleanArray,p:Profile,duration:Double?,check:()->Unit):List<RawTimestamp>{
        val raw=mutableListOf<RawTimestamp>();var start=-1
        for(i in decisions.indices){
            check()
            if(decisions[i]&&start<0)start=i
            else if(!decisions[i]&&start>=0){
                raw+=RawTimestamp(roundMillis(start*frameSeconds),roundMillis(i*frameSeconds));start=-1
            }
        }
        if(start>=0){
            val end=decisions.size*frameSeconds+lengthSeconds
            raw+=RawTimestamp(roundMillis(start*frameSeconds),roundMillis(if(duration==null)end else minOf(end,duration)))
        }
        return raw
    }
    /** Official fireredvad 0.0.2 uses NumPy convolution with a 5-frame causal
     * averaging kernel, initial progressive means, and inclusive threshold.
     * All source probabilities are FP32 -> Python Float64, not a second VAD.
     */
    private fun decisionFrames(probs:FloatArray,p:Profile,check:()->Unit):BooleanArray{
        val flags=BooleanArray(probs.size)
        val w=p.smoothWindow
        for(i in probs.indices){
            check()
            var sum=0.0
            if(i<w-1){
                for(j in 0..i)sum+=probs[j].toDouble()
                sum/=i+1
            }else{
                for(j in i-w+1..i)sum+=probs[j].toDouble()*(1.0/w)
            }
            flags[i]=sum>=p.threshold
        }
        // Faithful four-state machine. A transition requires t-start >= min,
        // i.e. min+1 consecutive binary decisions, not threshold-duration alone.
        var state=0;var speechStart=-1;var silenceStart=-1
        val decisions=BooleanArray(flags.size)
        for(i in flags.indices){
            check()
            when(state){
                0->if(flags[i]){state=1;speechStart=i}
                1->if(flags[i]){
                    if(i-speechStart>=p.minSpeechFrames){
                        state=2;decisions.fill(true,speechStart,i)
                    }
                }else{state=0;speechStart=-1}
                2->if(!flags[i]){state=3;silenceStart=i}
                3->if(!flags[i]){
                    if(i-silenceStart>=p.minSilenceFrames){state=0;speechStart=-1}
                }else{state=2;silenceStart=-1}
            }
            decisions[i]=state==2||state==3
        }
        val fixed=decisions.copyOf()
        for(i in 1 until decisions.size){
            check()
            if(!decisions[i-1]&&decisions[i])fixed.fill(true,maxOf(0,i-w),i)
        }
        val merged=fixed.copyOf();silenceStart=-1
        for(i in 1 until fixed.size){
            check()
            if(fixed[i-1]&&!fixed[i]&&silenceStart<0)silenceStart=i
            else if(!fixed[i-1]&&fixed[i]&&silenceStart>=0){
                if(i-silenceStart<p.minSilenceFrames)merged.fill(true,silenceStart,i)
                silenceStart=-1
            }
        }
        // extend_speech_frame is exactly 0 in WhisperJAV FireRed backend.
        val split=merged.copyOf()
        for(seg in timestamps(merged,p,null,check)){
            check()
            // Deliberately reproduce official rounded timestamp -> division ->
            // truncation, including binary rounding around hundredths.
            val first=(seg.startSeconds/frameSeconds).toInt()
            val last=(seg.endSeconds/frameSeconds).toInt()
            if(last-first<=p.maxSpeechFrames)continue
            val length=minOf(last,probs.size)-first
            var at=0
            while(length-at>p.maxSpeechFrames){
                check()
                val a=at+p.maxSpeechFrames/2;val b=at+p.maxSpeechFrames
                var lowest=a
                for(j in a+1 until b)if(probs[first+j]<probs[first+lowest])lowest=j
                split[first+lowest]=false
                at=lowest+1
            }
        }
        return split
    }
    // Match NumPy float32 pairwise reduction in _segment_confidence. Confidence
    // does not influence the downstream group/slice routing.
    private fun sum(p:FloatArray,start:Int,n:Int):Float {
        if(n<8){var x=-0.0f;for(i in 0 until n)x+=p[start+i];return x}
        if(n<=128){
            val a=FloatArray(8){p[start+it]};var i=8
            while(i<=n-8){for(k in 0..7)a[k]+=p[start+i+k];i+=8}
            var x=((a[0]+a[1])+(a[2]+a[3]))+((a[4]+a[5])+(a[6]+a[7]))
            while(i<n){x+=p[start+i];i++}
            return x
        }
        var left=n/2;left-=left%8
        return sum(p,start,left)+sum(p,start+left,n-left)
    }
    fun fromProbabilities(samples:Long,probabilities:FloatArray,s:Sensitivity,checkCancelled:()->Unit={}):VadPlan{
        checkCancelled()
        val frames=frameCount(samples)
        // Official 0.0.2 squeezes one-frame output into a scalar and fails its
        // list postprocessor; zero frames also cannot enter the DFSMN. Do not
        // claim either as successfully detected silence.
        require(frames>=2&&probabilities.size==frames&&probabilities.all{it.isFinite()&&it in 0f..1f}){
            "Incomplete/invalid official FireRedVAD frames; not classified as silence."
        }
        val p=profile(s);val probs=probabilities.copyOf()
        val decisions=decisionFrames(probs,p,checkCancelled)
        val raw=timestamps(decisions,p,samples/rate.toDouble(),checkCancelled)
        val segments=mutableListOf<Segment>()
        val duration=samples/rate.toDouble()
        for(r in raw){
            checkCancelled()
            if(r.endSeconds<=r.startSeconds)continue
            // Python/WhisperJAV uses /10 after multiplying seconds by 1000, not
            // a recovered integer frame index. Keep exact raw/padded histories.
            val a=maxOf(0,(r.startSeconds*1000/10).toInt());val b=minOf(probs.size,(r.endSeconds*1000/10).toInt())
            val confidence=if(b<=a)1f else sum(probs,a,b-a)/(b-a)
            var start=maxOf(0.0,r.startSeconds-p.startPadMs/1000.0)
            val end=minOf(duration,r.endSeconds+p.endPadMs/1000.0)
            if(segments.isNotEmpty()&&start<segments.last().endSeconds)start=segments.last().endSeconds
            if(end>start)segments+=Segment(start,end,(start*rate).toLong(),(end*rate).toLong(),r,confidence)
        }
        val groups=mutableListOf<MutableList<Segment>>()
        for(seg in segments){
            checkCancelled()
            if(groups.isEmpty()||seg.startSeconds-groups.last().last().endSeconds>p.gapSeconds||
                seg.endSeconds-groups.last().first().startSeconds>p.maxGroupSeconds)groups+=mutableListOf(seg)
            else groups.last().add(seg)
        }
        // Exact default min_group_duration_s=0; disabled. An initial padded
        // segment longer than maxGroup remains one group as upstream does.
        check(p.minGroupSeconds==0.0)
        val prepared=groups.map{g->
            val a=g.first().startSeconds;val b=g.last().endSeconds
            val first=(a*rate).toLong();val last=minOf(samples,(b*rate).toLong())
            require(first in 0 until last){"Unusable original PCM slice; no group was silently trimmed."}
            Group(g.toList(),a,b,first,last)
        }
        return VadPlan(samples,s,decisions,raw,segments.toList(),prepared)
    }

    data class Slice(val index:Int,val asrOffsetSeconds:Double,val asrEndSeconds:Double,
                     val startSample:Long,val endSample:Long){val sampleCount get()=endSample-startSample}
    data class Scene(val slice:Slice,val vad:VadPlan)
    class Prepared internal constructor(val sourceSamples:Long,val sensitivity:Sensitivity,val scenes:List<Scene>,private val pcm:FloatArray){
        val subtitleExportAllowed get()=false
        val asrReady get()=false
        fun materialize(sceneIndex:Int,group:Group,checkCancelled:()->Unit={}):FloatArray{
            val scene=scenes[sceneIndex];require(group in scene.vad.groups)
            return group.materialize({at,n->readSlice(pcm,scene.slice,at,n)},checkCancelled)
        }
    }
    private fun readSlice(pcm:FloatArray,s:Slice,at:Long,n:Int):FloatArray{
        require(at>=0&&n>=0&&at<=s.sampleCount&&n.toLong()<=s.sampleCount-at)
        val first=s.startSample+at
        return pcm.copyOfRange(first.toInt(),(first+n).toInt())
    }
    private fun slices(samples:Long,scenes:List<StudioSemanticScenes.Scene>,check:()->Unit):List<Slice>{
        require(scenes.size in 1..32)
        var previous=0.0;val duration=samples/rate.toDouble()
        return scenes.mapIndexed{i,s->
            check()
            require(s.startSec.isFinite()&&s.endSec.isFinite()&&s.startSec>=0&&s.endSec>s.startSec&&s.endSec<=duration+.001&&
                kotlin.math.abs(s.startSec-previous)<=.001&&s.startPadSec in 0.0..0.35&&s.endPadSec in 0.0..0.35)
            if(i==0)require(s.startPadSec==0.0)
            previous=s.endSec
            if(i==scenes.lastIndex)require(kotlin.math.abs(previous-duration)<=.001)
            val start=roundMillis(maxOf(0.0,s.startSec-s.startPadSec));val end=roundMillis(s.endSec+s.endPadSec)
            val first=(start*rate).toLong();val last=minOf(samples,(end*rate).toLong())
            require(first in 0 until last)
            Slice(i,start,end,first,last)
        }
    }
    /** QA-only exact default Semantic scene geometry + externally supplied
     * official FireRed probabilities. Current app has no verified Kaldi/DFSMN
     * end-to-end source frontend, so no public debug/preset route calls this.
     */
    internal fun prepareFromProbabilities(samples:Long,read:(Long,Int)->FloatArray,s:Sensitivity,
        probabilities:(Slice,(Long,Int)->FloatArray)->FloatArray,checkCancelled:()->Unit={}):Prepared =
        prepareWith(samples,read,s,checkCancelled,
            detect={n,r,p->StudioSemanticScenes.detect(n,r,minimum=p.sceneMinSeconds,maximum=p.sceneMaxSeconds,checkCancelled=checkCancelled)},
            probabilities=probabilities)

    internal fun prepareWith(samples:Long,read:(Long,Int)->FloatArray,s:Sensitivity,checkCancelled:()->Unit={},
        detect:(Long,(Long,Int)->FloatArray,Profile)->List<StudioSemanticScenes.Scene>,
        probabilities:(Slice,(Long,Int)->FloatArray)->FloatArray):Prepared{
        checkCancelled()
        require(samples in 1..maxQaSamples)
        val data=FloatArray(samples.toInt());var at=0
        while(at<data.size){
            checkCancelled();val n=minOf(32768,data.size-at);val b=read(at.toLong(),n)
            require(b.size==n&&b.all{it.isFinite()&&it in -1f..1f});b.copyInto(data,at);at+=n
        }
        val stable:(Long,Int)->FloatArray={i,n->
            require(i>=0&&n>=0&&i<=samples&&n.toLong()<=samples-i)
            data.copyOfRange(i.toInt(),i.toInt()+n)
        }
        val parts=slices(samples,detect(samples,stable,profile(s)),checkCancelled)
        val rows=parts.map{slice->
            checkCancelled()
            require(frameCount(slice.sampleCount)>=2){"Fidelity scene too short for official offline FireRedVAD; not silent."}
            val local:(Long,Int)->FloatArray={i,n->checkCancelled();readSlice(data,slice,i,n)}
            Scene(slice,fromProbabilities(slice.sampleCount,probabilities(slice,local),s,checkCancelled))
        }
        checkCancelled()
        return Prepared(samples,s,rows,data)
    }
}
