package com.studiosubtitle

import java.io.File
import kotlin.math.roundToLong

/** Bounded QA orchestration, not a published preset. Speech spans are supplied
 * by the caller; this does not detect speech or infer that empty decode is silence.
 * SRT is all-or-nothing: incomplete results carry only diagnostic counts.
 */
internal object StudioClassicBalancedMultiTrial {
    private const val maxSourceSamples=120L*16000
    private const val maxWindows=1500
    private const val maxCues=2500
    private const val maxCueBytes=4096
    private const val maxTextBytes=4*1024*1024
    enum class Status { COMPLETE, INCOMPLETE, NO_MAPPED_SPEECH }
    enum class Reason { UNALIGNED_EXTENT, SUBSTRIDE, WINDOW_LIMIT, UNMEASURED, UNRECOVERED_TAIL, OUTPUT_LIMIT }
    data class Result(val status:Status,val reason:Reason?,val cues:List<Cue>,val srt:String,
                      val windows:Int,val committedTokens:Int,val consumedFrames:Long)

    /** The caller must reserve the verified immutable model directory for this entire QA job. */
    fun runVerified(directory:File, originalSamples:Long, speech:List<StudioClassicSpeechMap.Span>,
                    source:(Long,Int)->FloatArray,checkCancelled:()->Unit={},
                    progress:(Long,Long)->Unit={_,_->}):Result {
        checkCancelled()
        require(originalSamples in 1..maxSourceSamples&&speech.size<=4096)
        val m=StudioClassicSpeechMap(speech,originalSamples)
        if(m.samples<320)
            return run(originalSamples,speech,source,{error("Unexpected decode in invalid extent.")},checkCancelled,progress)
        return StudioClassicBalancedNative.withCommittedSessionVerified(directory,checkCancelled){session->
            run(originalSamples,speech,source,session::decode,checkCancelled,progress)
        }
    }

    internal fun run(originalSamples:Long,speech:List<StudioClassicSpeechMap.Span>,
                     source:(Long,Int)->FloatArray,decode:(FloatArray)->StudioClassicBalancedWords.CommittedResult,
                     checkCancelled:()->Unit={},progress:(Long,Long)->Unit={_,_->}):Result {
        checkCancelled()
        require(originalSamples in 1..maxSourceSamples&&speech.size<=4096){"Balanced QA accepts at most 120 seconds."}
        val map=StudioClassicSpeechMap(speech,originalSamples)
        var cursor=0L;var windows=0;var committed=0;var textBytes=0
        var pending=emptyList<Int>();var lastSpeech=0.0
        val cues=mutableListOf<Cue>()
        fun incomplete(reason:Reason):Result {
            checkCancelled()
            return Result(Status.INCOMPLETE,reason,emptyList(),"",windows,committed,cursor)
        }
        if(map.samples==0L)return Result(Status.NO_MAPPED_SPEECH,null,emptyList(),"",0,0,0)
        // Pinned Faster-Whisper uses floor(samples / hop) content frames.
        // Keep real PCM separate from the frame count: the fractional tail is
        // still part of the feature input, never silently dropped or fabricated.
        val total=map.samples/160
        if(total<2)return incomplete(Reason.SUBSTRIDE)
        while(cursor<total){
            checkCancelled()
            if(windows==maxWindows)return incomplete(Reason.WINDOW_LIMIT)
            val frames=minOf(3000L,total-cursor).toInt()
            if(frames<2)return incomplete(Reason.SUBSTRIDE)
            val remaining=map.samples-cursor*160
            val count=minOf(480_000L,remaining).toInt()
            val pcm=map.read(cursor*160,count,source,checkCancelled)
            pcm.forEachIndexed{i,v->
                if(i and 4095==0)checkCancelled()
                require(v.isFinite()&&v in -1f..1f){"Invalid normalized Balanced QA source PCM."}
            }
            val raw=decode(pcm);windows++
            checkCancelled()
            require(raw.raw.frames==frames){"Balanced QA decoded extent mismatch."}
            val selected=StudioClassicBalancedWords.committedIds(raw.raw,checkCancelled)
            if(selected.isEmpty())return incomplete(Reason.UNMEASURED)
            // Conservative no-loss QA policy: every prior pending token must be
            // discharged in the *committed* prefix now, not just appear in raw IDs.
            if(pending.isNotEmpty()&&selected.take(pending.size)!=pending)
                return incomplete(Reason.UNRECOVERED_TAIL)
            val measured=StudioClassicCommittedTiming.measure(raw,cursor,lastSpeech,checkCancelled)
            require(measured.nextFrame in cursor+1..minOf(cursor+frames,total))
            // A terminal maximum-size window cannot contain an additional
            // fractional frame. If the measured seek would skip that tail,
            // fail closed rather than publish a truncated transcript.
            if(measured.nextFrame==total&&count.toLong()!=remaining)
                return incomplete(Reason.UNALIGNED_EXTENT)
            val newCues=mutableListOf<Cue>();var newBytes=0
            var originalEnd=cues.lastOrNull()?.endMs?:0L
            val limitMs=originalSamples/16
            for(segment in measured.smoothing.segments){
                checkCancelled()
                require(segment.words.isNotEmpty())
                var cueStart=-1L;var wordEnd=originalEnd
                for(word in segment.words){
                    checkCancelled()
                    val (s,e)=map.upstreamWordSeconds(word.startSeconds,word.endSeconds)
                    require(s.isFinite()&&e.isFinite()&&s>=0.0&&e>=s&&e<=originalSamples/16000.0)
                    val start=(s*1000).roundToLong();val end=(e*1000).roundToLong()
                    require(start>=wordEnd&&end>=start&&end<=limitMs){"Invalid Balanced restored word bounds."}
                    if(cueStart<0)cueStart=start
                    wordEnd=end
                }
                val text=segment.words.joinToString(""){it.slot.merged.text}
                require(cueStart>=originalEnd&&wordEnd>cueStart&&text.isNotBlank()&&
                    text.none{it.isISOControl()&&it!='\n'&&it!='\t'}&&text.split('\n').all{it.isNotBlank()}) {
                    "Invalid Balanced restored cue."
                }
                val bytes=text.toByteArray(Charsets.UTF_8).size
                if(bytes !in 1..maxCueBytes||textBytes+newBytes+bytes>maxTextBytes||
                    cues.size+newCues.size>=maxCues)return incomplete(Reason.OUTPUT_LIMIT)
                newBytes+=bytes
                newCues+=Cue(cueStart,wordEnd,text)
                originalEnd=wordEnd
            }
            require(newCues.isNotEmpty()&&newCues.joinToString(""){it.text}==raw.words.joinToString(""){it.text}&&
                measured.smoothing.segments.flatMap{it.words}.flatMap{it.slot.merged.ids}==selected)
            if(measured.nextFrame==total&&measured.pending.isNotEmpty())return incomplete(Reason.UNRECOVERED_TAIL)
            cues+=newCues;textBytes+=newBytes;committed+=selected.size
            cursor=measured.nextFrame;lastSpeech=measured.lastSpeechTimestamp;pending=measured.pending
            progress(cursor,total)
        }
        checkCancelled()
        if(pending.isNotEmpty()||cues.isEmpty())return incomplete(Reason.UNRECOVERED_TAIL)
        return Result(Status.COMPLETE,null,cues.toList(),Subtitle.srt(cues,preserveRecognizerSpacing=true),windows,committed,cursor)
    }
}
