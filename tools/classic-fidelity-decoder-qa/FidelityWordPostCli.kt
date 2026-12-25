package com.studiosubtitle

import java.io.File
import java.util.Base64
import kotlin.math.abs

/** Computes independent decisions before loading expected stage outputs. */
internal object FidelityWordPostCli {
    private val p=StudioFidelityWordPost
    private fun text(v:String)=if(v=="-") "" else Base64.getDecoder().decode(v).toString(Charsets.UTF_8)
    private fun ids(v:String)=if(v=="-") emptyList() else v.split(',').map(String::toInt)
    private fun near(a:Double,b:String,eps:Double=1e-12){
        check(a.isFinite() && abs(a-b.toDouble())<=eps){"numeric mismatch: "+a+" != "+b+" at "+eps}
    }
    private fun verify(q:StudioFidelityWordPost.Window,decs:StudioFidelityWordPost.Result,rows:List<String>,probEps:Double):Pair<Int,Double>{
        var i=0;var n=0;var maxP=0.0
        fun next(tag:String)=rows[i++].split('\t').also{check(it.first()==tag)}
        val plan=next("PLAN");check(q.pending==ids(plan[1]) && q.cursor==plan[2].toInt() && q.single==(plan[3]=="1"))
        for(s in q.spans){val span=next("SPAN");check(s.tokens==ids(span[1]));near(s.start,span[2]);near(s.end,span[3])}
        for(s in decs.segments){
            val out=next("OUT");near(s.start,out[1]);near(s.end,out[2]);check(s.words.size==out[3].toInt())
            for(w in s.words){
                val line=next("W");check(w.text==text(line[1]));near(w.start,line[2]);near(w.end,line[3])
                near(w.prob,line[4],probEps);maxP=maxOf(maxP,abs(w.prob-line[4].toDouble()));n++
            }
        }
        val c=next("CURSOR");check(decs.nextSeek==c[1].toInt());near(decs.lastSpeech,c[2]);check(i==rows.size)
        return n to maxP
    }
    fun actual(case:String,which:String,d:File,q:StudioFidelityWordPost.Window,raw:List<StudioFidelityTinyAlignment.Word>){
        val out=p.attach(q,raw,0.0)
        val (n,dp)=verify(q,out,File(d,"post-real.tsv").readLines(),0.0001)
        println("VERIFIED_COMMITTED_WORD_WINDOW "+listOf(case,which,q.spans.size,q.text.size,q.pending.size,n,out.nextSeek,out.lastSpeech,dp))
    }
    @JvmStatic fun main(args:Array<String>){
        val rows=File(args.single(),"post-cases.tsv").readLines()
        val cuts=rows.indices.filter{rows[it].startsWith("CASE\t")}+rows.size
        var words=0;var nSpans=0;var pending=0;var retries=0;var crossed=0
        for((start,end) in cuts.zipWithNext()){
            val h=rows[start].split('\t')
            val q=p.commit(ids(h[2]),h[3].toInt(),h[4].toInt())
            var k=start+1
            val raw=mutableListOf<StudioFidelityTinyAlignment.Word>()
            while(rows[k].startsWith("RAW\t")){
                val r=rows[k++].split('\t')
                raw+=StudioFidelityTinyAlignment.Word(text(r[1]),ids(r[2]),r[3].toInt(),r[4].toInt(),r[5].toDouble())
            }
            val out=p.attach(q,raw,h[5].toDouble())
            try {words+=verify(q,out,rows.subList(k,end),0.0).first}
            catch(e:Exception){throw IllegalStateException("Synthetic seeded case "+h[1],e)}
            nSpans+=q.spans.size;pending+=q.pending.size
            if(q.pending.isNotEmpty())retries++
            val bounds=q.spans.runningFold(0){a,b->a+b.tokens.count{it<p.EOT}}.drop(1).dropLast(1)
            val owns=raw.runningFold(0){a,b->a+b.ids.size}
            if(bounds.any{it !in owns})crossed++
        }
        check(cuts.size-1==162 && retries>0 && crossed>0)
        println("VERIFIED_PINNED_SYNTHETIC_WORD_POST cases="+(cuts.size-1)+" spans="+nSpans+" rows="+words+
            " pendingIDs="+pending+" windowsWithDeferredTail="+retries+" rawTokenGroupsCrossingPartitions="+crossed)
    }
}
