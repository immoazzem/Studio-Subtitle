package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Test-only interrogation of the actual untouched ranker. Records exact top-3 and accumulated scores at the first divergence. */
internal object FidelityScoreBoundaryCli {
    data class H(val ids:List<Int>,val sum:Float)
    data class R(val before:Float,val ranked:List<Pair<Int,Float>>)
    private fun ids(s:String)=s.split(',').map(String::toInt)
    @Suppress("UNCHECKED_CAST") @JvmStatic fun main(args:Array<String>){val d=File(args.single());val p=StudioFidelityTinyPolicy
        val steps=File(d,"steps.tsv").readLines();val refs=File(d,"top.tsv").readLines().map{l->val v=l.split('\t');R(v[2].toFloat(),(0..2).map{v[3+2*it].toInt() to v[4+2*it].toFloat()})}
        val method=StudioFidelityTinyBeam2::class.java.getDeclaredMethod("bestThree",FloatArray::class.java);method.isAccessible=true
        val native=StudioFidelityTinyBeam2(1.0);var actualCurrent=listOf(H(emptyList(),0f),H(emptyList(),0f));var first=-1;var rowTokenDifferences=0;var maxLp=0.0
        var controlled=listOf(H(emptyList(),0f),H(emptyList(),0f));val finished=linkedMapOf<List<Int>,H>()
        for((i,line) in steps.withIndex()){val v=line.split('\t');val want=v.drop(1).map(::ids);val ranks=listOf(refs[2*i],refs[2*i+1]);val opts=linkedMapOf<List<Int>,H>()
            for(b in 0..1){check(controlled[b].sum==ranks[b].before);for((id,lp)in ranks[b].ranked){val seq=controlled[b].ids+id;opts[seq]=H(seq,controlled[b].sum+lp)}}
            val next=mutableListOf<H>();for(h in opts.values.sortedByDescending{it.sum}){if(h.ids.last()==p.eot){val seq=h.ids.dropLast(1);if(finished.size<2)finished[seq]=H(seq,h.sum)}else{next+=h;if(next.size==2)break}}
            check(next.map{it.ids}==want && ((finished.size==2)==(v[0]=="1"))){"Exact scored candidates lost source order at ${i+1}"};controlled=next
            if(first>=0)continue
            val buf=ByteBuffer.wrap(File(d,"filtered-$i.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();val rows=(0..1).map{FloatArray(p.vocab).also(buf::get)};check(!buf.hasRemaining());val evidence=mutableListOf<String>()
            for(b in 0..1){val got=method.invoke(native,rows[b]) as List<Pair<Int,Float>>;val T=ranks[b];if(got.map{it.first}!=T.ranked.map{it.first})rowTokenDifferences++
                val tid=T.ranked.toMap();for((id,lp)in got){val tl=tid[id];if(tl!=null){maxLp=maxOf(maxLp,abs(lp.toDouble()-tl));val a=actualCurrent[b].sum+lp;val r=T.before+tl;evidence+="parent=$b token=$id sourcePrev=${T.before} nativePrev=${actualCurrent[b].sum} sourceLP=$tl nativeLP=$lp sourceTotal=$r nativeTotal=$a sourceBits=${r.toRawBits()} nativeBits=${a.toRawBits()}"}}}
            val out=native.advance(rows);if(out.live.map{it.ids}!=want){first=i+1;println("RANKER_FIRST_DIFFERENCE step=$first sourceSuffix=${want.map{it.last()}} nativeSuffix=${out.live.map{it.ids.last()}} rowTop3IdDifferences=$rowTokenDifferences maxLocalLPDelta=$maxLp");evidence.forEach{println("RANKER_SCORE $it")}};actualCurrent=out.live.map{H(it.ids,it.sum)}
        }
        val w=finished.values.maxBy{it.sum.toDouble()/it.ids.size}.ids;check(w==ids(File(d,"winner.txt").readText().trim()));check(first==15){"Previously measured failure did not reproduce independently: $first"}
        println("RANKER_CONTROL exact_source_normalized_top3=all_${steps.size}_live_steps_and_winner sourceWinnerIDs=${w.size} native_first_divergence=$first")
    }
}
