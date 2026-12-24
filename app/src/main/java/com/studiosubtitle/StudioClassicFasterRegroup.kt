package com.studiosubtitle

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.ceil

/**
 * Pinned stable-ts db1358d default regroup algorithm only:
 * isp_cm_sp=.* /。/?/？_sg=.5_sp=,* /，++++50_sl=70_cm.
 * This class deliberately does not implement other regroup algorithms, locks,
 * sentence rewriting or the subsequent WhisperJAV Japanese cleanup.
 */
internal object StudioClassicFasterRegroup {
    data class Cue(val words:List<StudioClassicFasterWordTiming.Word>) {
        val start get()=words.first().start
        val end get()=words.last().end
        val text get()=words.joinToString(""){it.text}
        val ids get()=words.flatMap{it.ids}
    }
    data class Result(val stages:List<List<Cue>>,val complete:Boolean,val sourceBoundariesValid:Boolean){
        val cues get()=stages.last()
    }
    private fun rounded(v:Double):Double {
        require(v.isFinite())
        if(v==0.0)return v
        val r=BigDecimal(v).setScale(3,RoundingMode.HALF_EVEN).toDouble()
        return if(r==0.0&&v<0.0)-0.0 else r
    }
    // curr_max_dur is NumPy float64, so Python's round dispatches to
    // np.float64.__round__ (rint after scaling), not CPython float.__round__.
    private fun numpyRounded(v:Double)=Math.rint(v*1000.0)/1000.0
    private fun size(s:String)=s.codePointCount(0,s.length)
    private fun specialPeriod(s:String):Boolean{
        if(!s.endsWith("."))return false
        val trimmed=s.trim()
        if(trimmed.isEmpty()||trimmed[0] !in 'A'..'Z'&&trimmed[0] !in '0'..'9')return false
        return trimmed.codePoints().filter{it!=46&&it !in 65..90&&it !in 48..57}.count()<3
    }
    private fun clamp(cue:Cue):Cue {
        val words=cue.words.toMutableList()
        if(words.size<2)return cue
        val durations=words.map{rounded(it.end-it.start)}.sorted()
        val max=2.5*durations[durations.size/2]
        if(max==0.0)return cue
        val first=words.first()
        if(rounded(first.end-first.start)>max)words[0]=first.copy(start=numpyRounded(numpyRounded(first.end-max)))
        val last=words.last()
        if(rounded(last.end-last.start)>max)words[words.lastIndex]=last.copy(end=numpyRounded(numpyRounded(last.start+max)))
        return Cue(words)
    }
    private fun split(c:Cue,indices:List<Int>):List<Cue>{
        // Default isp removes special-period split positions for every split method.
        val cuts=indices.distinct().sorted().filter{it in 0 until c.words.lastIndex&&!specialPeriod(c.words[it].text)}
        if(cuts.isEmpty())return listOf(c)
        var prev=0
        return (cuts+c.words.lastIndex).map { idx->Cue(c.words.subList(prev,idx+1).toList()).also {prev=idx+1} }
    }
    private fun punctuation(c:Cue,pair:Pair<String,String>,single:List<String>,minChars:Int=0):List<Cue>{
        if(c.words.size<2||c.words.sumOf{size(it.text)}<minChars)return listOf(c)
        val cuts=mutableListOf<Int>()
        for(i in 0 until c.words.lastIndex){
            val word=c.words[i].text
            if(word.endsWith(pair.first)&&c.words[i+1].text.startsWith(pair.second))cuts+=i
            for(p in single){
                if(word.endsWith(p))cuts+=i
                else if(i!=0&&word.startsWith(p))cuts+=i-1
            }
        }
        return split(c,cuts)
    }
    private fun splitLength(c:Cue):List<Cue>{
        if(c.words.size<2)return listOf(c)
        val count=c.words.sumOf{size(it.text)}
        if(count<=70)return listOf(c)
        val splits=ceil(count/70.0).toInt()
        val per=count.toDouble()/splits
        var total=0
        val cum=c.words.dropLast(1).map{total+=size(it.text);total}
        val cuts=(1 until splits).map{i->
            // NumPy argmin chooses the first index on ties.
            cum.indices.minBy{j->abs(cum[j]-i*per)}
        }
        return split(c,cuts)
    }

    /** Diagnostic output exactly follows default regroup even if incoming timestamps overhang.
     * Gate reports false instead of clamping to source or dropping raw text.
     */
    fun apply(input:StudioClassicFasterStableTimeline.Result,sourceSamples:Long,checkCancelled:()->Unit={}):Result {
        checkCancelled()
        require(sourceSamples in 0..120L*16000)
        require(input.adjusted.size<=1792&&input.adjusted.sumOf{it.words.size}<=1792)
        val start=input.adjusted.map { s->
            checkCancelled()
            require(s.words.isNotEmpty()&&s.words.all{it.text.isNotEmpty()&&it.start.isFinite()&&it.end.isFinite()&&it.start<=it.end})
            Cue(s.words.toList())
        }
        val stages=mutableListOf(start)
        fun next(f:(Cue)->List<Cue>){stages+=stages.last().flatMap{c->checkCancelled();f(c)}}
        next{listOf(clamp(it))}
        next{punctuation(it,"." to " ", listOf("。","?","？"))}
        next{c->split(c,(0 until c.words.lastIndex).filter {c.words[it+1].start-c.words[it].end>.5})}
        next{punctuation(it,"," to " ",listOf("，"),50)}
        next(::splitLength)
        next{listOf(clamp(it))}
        val final=stages.last()
        val words=final.flatMap{it.words}
        val complete=input.allTextCovered&&input.omitted.none{s->s.tokens.any{it<50257}}&&
            start.flatMap{it.ids}==final.flatMap{it.ids}&&start.joinToString(""){it.text}==final.joinToString(""){it.text}
        val limit=sourceSamples/16000.0
        val safe=input.sourceBoundariesValid&&words.all{it.start in 0.0..limit&&it.end in it.start..limit}&&
            words.zipWithNext().all{(a,b)->a.end<=b.start}
        return Result(stages,complete,safe)
    }
}
