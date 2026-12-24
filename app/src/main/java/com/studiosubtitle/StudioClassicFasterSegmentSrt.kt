package com.studiosubtitle

import java.util.Locale

/**
 * Independent stable-ts segment-only SRT formatting candidate; no file write,
 * user-facing preset selection or export. This is only for previously validated
 * source word groups after the unresolved Japanese dialogue phases are settled.
 * Mirrors default result_to_srt_vtt(..., word_level=false, segment_level=true,
 * strip=true), including apply_min_dur=.02 segment merges and no terminal newline.
 */
internal object StudioClassicFasterSegmentSrt {
    sealed interface Outcome
    data class Candidate(val text:String,val raw:List<StudioClassicFasterRegroup.Cue>):Outcome
    data class Blocked(val reason:String,val raw:List<StudioClassicFasterRegroup.Cue>):Outcome

    private fun pySpace(c:Char):Boolean=c in '\u0009'..'\u000d'||c in '\u001c'..'\u0020'||
        c=='\u0085'||c=='\u00a0'||c=='\u1680'||c in '\u2000'..'\u200a'||
        c=='\u2028'||c=='\u2029'||c=='\u202f'||c=='\u205f'||c=='\u3000'
    private fun millis(t:Double):Long?{
        if(!t.isFinite()||t<0.0||t>120.0||t.toRawBits()==(-0.0).toRawBits())return null
        val n=Math.rint(t*1000).toLong()
        return n.takeIf{it/1000.0==t}
    }
    private fun timestamp(t:Double):String{
        val n=requireNotNull(millis(t))
        return String.format(Locale.ROOT,"%02d:%02d:%02d,%03d",n/3600000,n/60000%60,n/1000%60,n%1000)
    }

    fun formatIndependent(input:List<StudioClassicFasterRegroup.Cue>,sourceSamples:Long,
                          priorCoverageValid:Boolean,priorBoundsValid:Boolean,
                          checkCancelled:()->Unit={}):Outcome{
        checkCancelled()
        require(sourceSamples in 0..120L*16000)
        require(input.size<=1792&&input.sumOf{it.words.size}<=1792)
        val raw=input.map{c->checkCancelled();StudioClassicFasterRegroup.Cue(c.words.map{it.copy(ids=it.ids.toList())})}
        if(!priorCoverageValid||!priorBoundsValid)return Blocked("Prior source text or time coverage is incomplete; no candidate.",raw)
        if(raw.any{it.words.isEmpty()})return Blocked("Wordless cue; no candidate.",raw)
        val all=raw.flatMap{it.words}
        val limit=sourceSamples/16000.0
        if(all.any{w->millis(w.start)==null||millis(w.end)==null||w.start>w.end||w.end>limit}||
            all.zipWithNext().any{(a,b)->a.end>b.start})
            return Blocked("Invalid, non-millisecond, overlapping or out-of-source timeline; no candidate.",raw)
        val groups=raw.map{it.words}.toMutableList()
        fun dur(i:Int)=groups[i].last().end-groups[i].first().start
        // Pinned WhisperResult.apply_min_dur(min_dur=.02, inplace=False).
        // Its following intra-segment word merges cannot alter the text or endpoints of
        // an ordered segment; they aren't needed for this segment-only format output.
        var max_i=groups.lastIndex
        if(max_i>0){
            for(i in groups.indices.reversed()){
                checkCancelled()
                if(max_i==0)break
                if(dur(i)<.02){
                    val left=when{
                        i==max_i->i-1
                        i==0->i
                        dur(i+1)<dur(i-1)->i-1
                        else->i
                    }
                    groups[left]=groups[left]+groups[left+1]
                    groups.removeAt(left+1)
                    max_i--
                }
            }
        }
        check(groups.flatten()==all){"Segment min-duration processing changed original word identity"}
        val text=groups.mapIndexed{i,ws->
            checkCancelled()
            val content=ws.joinToString(""){it.text}.trim(::pySpace).replace("\n ","\n")
            "${i+1}\n${timestamp(ws.first().start)} --> ${timestamp(ws.last().end)}\n$content"
        }.joinToString("\n\n")
        checkCancelled()
        return Candidate(text,raw)
    }
}
