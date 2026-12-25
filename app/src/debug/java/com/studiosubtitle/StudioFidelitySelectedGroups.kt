package com.studiosubtitle

import java.io.File

/** Real detector-to-Tiny diagnostic. Only the Aggressive profile is in scope.
 * No PCM, boundaries or decisions are taken from a reference output, and no subtitle is exported. */
internal object StudioFidelitySelectedGroups {
    data class Segment(val result:StudioFidelityMultiWindow.Output,val avgLogprob:Double)
    data class GroupResult(val segments:List<Segment>, val windowCount:Int) {
        fun rows()=segments.map { (s,lp)->StudioFidelityGroupTimeline.Raw(s.start,s.end,s.text,lp) }
    }
    data class Result(val prepared:StudioClassicFidelityPlan.Prepared,
                      val timeline:StudioFidelityPreparedTimeline.Output<GroupResult>)

    fun run(audio:FloatArray,cmvn:File,graph:File,m:StudioFidelityTinyDecoder.Graphs,
            a:StudioFidelityTinyAligner.Runtime,lanes:Int,check:()->Unit={}):Result {
        val prepared=StudioClassicFidelityPlan.prepareFromProbabilities(audio.size.toLong(),
            {at,n->audio.copyOfRange(at.toInt(),at.toInt()+n)},StudioClassicFidelityPlan.Sensitivity.AGGRESSIVE,
            probabilities={slice,read->StudioFidelityFireRedFeatures.detectScene(
                read(0,slice.sampleCount.toInt()),cmvn,graph,check).probabilities},checkCancelled=check)
        return collectAll(prepared,check){group->decode(group,m,a,lanes,check)}
    }

    /** An unavailable group must not silently yield partial subtitles; an actual empty result is valid. */
    internal fun collectAll(prepared:StudioClassicFidelityPlan.Prepared,check:()->Unit={},
                            decode:(FloatArray)->GroupResult?):Result {
        val output=StudioFidelityPreparedTimeline.collect(prepared,check,
            decode={group->checkNotNull(decode(group)){"Missing detector-selected group; no candidate."}},rows=GroupResult::rows)
        return Result(prepared,output)
    }

    private fun decode(audio:FloatArray,m:StudioFidelityTinyDecoder.Graphs,a:StudioFidelityTinyAligner.Runtime,
                       lanes:Int,check:()->Unit):GroupResult {
        val mel=StudioFidelityOpenAiMel.fromPcm(audio,check)
        val x=StudioFidelityMultiWindow(mel.contentFrames)
        var windows=0;val records=mutableListOf<Segment>()
        while(x.frames>0) {
            check();check(++windows<=12){"Unexpected Fidelity seek loop; no candidate."}
            val seek=x.seek;val frames=x.frames
            val window=checkNotNull(mel.window(seek, checkCancelled=check))
            check(window.framesRead==frames)
            val features=m.encode(window.values)
            val beam=StudioFidelityTinyBeam2.recognize(m,features,x.prompt.toIntArray(),1.0,onFrame={check()})
            check(beam.natural && beam.result.padded==0){"Unverified Tiny finalization; no candidate."}
            val score=beam.result.avgLogprob
            if(x.skip(beam.noSpeech,score))continue
            val q=StudioFidelityWordPost.commit(beam.result.candidates[beam.result.winner].ids,seek,frames)
            val rawWords=if(q.text.isEmpty())emptyList() else a.align(m,features,q.text.toIntArray(),frames,lanes).words
            val post=StudioFidelityWordPost.attach(q,rawWords,x.lastSpeech)
            val first=x.segments.size
            x.commit(q,post,0.0,a::decodeText)
            for(i in first until x.segments.size)records+=Segment(x.segments[i],score)
        }
        return GroupResult(records,windows)
    }
}
