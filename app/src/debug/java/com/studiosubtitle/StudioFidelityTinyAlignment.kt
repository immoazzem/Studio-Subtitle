package com.studiosubtitle

import kotlin.math.exp
import kotlin.math.sqrt
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.io.ByteArrayOutputStream

/** Debug-only Japanese OpenAI Whisper find_alignment, CPU/Tiny, width 7, QK scale 1.
 * No production export, audio timeline mutation, or claim about other Whisper models.
 * Upstream source: OpenAI Whisper 5f86d1d (MIT, included in assets/notices). */
internal object StudioFidelityTinyAlignment {
    data class Word(val text:String,val ids:List<Int>,val startTick:Int,val endTick:Int,val probability:Double)
    internal fun tokenProbs(logits:FloatArray,text:IntArray,vocab:Int=51865,eot:Int=50257,lanes:Int=4):FloatArray {
        require(vocab in 2..51865 && eot in 1 until vocab && text.size in 1..224 && text.all{it in 0 until eot})
        require(lanes==4||lanes==8||lanes==16)
        require(logits.size==(text.size+5)*vocab && logits.all{it.isFinite()})
        return FloatArray(text.size){i->
            val offset=(3+i)*vocab
            var m=Float.NEGATIVE_INFINITY
            for(j in 0 until eot)m=maxOf(m,logits[offset+j])
            // Pinned ATen CPU SoftMaxKernel / vec::reduce_all use architecture-width
            // independent FP32 accumulators, then a shuffle-tree reduction and 1/sum.
            // A Double denominator is more accurate but *not* that probability.
            val parts=FloatArray(lanes);var chosen=0f
            for(j in 0 until eot){
                val v=exp((logits[offset+j]-m).toDouble()).toFloat()
                parts[j and (lanes-1)]+=v
                if(j==text[i])chosen=v
            }
            val sum=if(eot<lanes){
                var a=parts[0];for(j in 1 until eot)a+=parts[j];a
            }else{
                var step=lanes/2
                while(step>0){for(j in 0 until step)parts[j]+=parts[j+step];step/=2}
                parts[0]
            }
            chosen*(1f/sum)
        }
    }
    /** Output includes EOT boundary row: [number of text tokens + 1, melFrames / 2]. */
    internal fun matrix(raw:FloatArray,heads:Int,seq:Int,stride:Int,frames:Int):FloatArray {
        require(heads in 1..6 && seq in 6..229 && stride in 1..1500 && frames in 2..stride*2+1)
        require(raw.size==heads*seq*stride && raw.all{it.isFinite()})
        val cols=frames/2
        val out=FloatArray((seq-4)*cols)
        val normalized=FloatArray(seq*cols);val median=FloatArray(7)
        for(h in 0 until heads){
            for(r in 0 until seq){
                val start=(h*seq+r)*stride
                var m=Float.NEGATIVE_INFINITY
                for(c in 0 until cols)m=maxOf(m,raw[start+c])
                var sum=0.0
                for(c in 0 until cols){
                    val v=exp((raw[start+c]-m).toDouble()).toFloat();normalized[r*cols+c]=v;sum+=v
                }
                for(c in 0 until cols)normalized[r*cols+c]=(normalized[r*cols+c]/sum).toFloat()
            }
            for(c in 0 until cols){
                var sum=0.0
                for(r in 0 until seq)sum+=normalized[r*cols+c]
                val mean=(sum/seq).toFloat()
                var sq=0.0
                for(r in 0 until seq){val d=normalized[r*cols+c]-sum/seq;sq+=d*d}
                val sd=sqrt(sq/seq).toFloat();require(sd.isFinite()&&sd>0f){"Degenerate cross-attention; no timing."}
                for(r in 0 until seq)normalized[r*cols+c]=(normalized[r*cols+c]-mean)/sd
            }
            for(r in 3 until seq-1) for(c in 0 until cols){
                val v=if(cols<=3)normalized[r*cols+c] else {
                    for(k in -3..3){val j=c+k;val reflect=if(j<0)-j else if(j>=cols)2*cols-2-j else j
                        median[k+3]=normalized[r*cols+reflect]}
                    median.sort();median[3]
                }
                out[(r-3)*cols+c]+=v
            }
        }
        for(i in out.indices){out[i]/=heads.toFloat();require(out[i].isFinite())}
        return out
    }
    // The CPU source chooses left in every tie; do not replace with Math.min.
    internal fun path(matrix:FloatArray,rows:Int,cols:Int):List<Pair<Int,Int>> {
        require(rows in 2..225 && cols in 1..1500 && matrix.size==rows*cols && matrix.all{it.isFinite()})
        val width=cols+1;val cost=FloatArray((rows+1)*width){Float.POSITIVE_INFINITY}
        val direction=ByteArray(cost.size);cost[0]=0f
        for(c in 1..cols)for(r in 1..rows){
            val at=r*width+c;val d=cost[at-width-1];val u=cost[at-width];val l=cost[at-1]
            val t=if(d<u&&d<l)0 else if(u<d&&u<l)1 else 2
            cost[at]=(if(t==0)d else if(t==1)u else l)-matrix[(r-1)*cols+c-1];direction[at]=t.toByte()
        }
        require(cost[rows*width+cols].isFinite()){"No finite timing path."}
        var r=rows;var c=cols;val result=ArrayList<Pair<Int,Int>>(rows+cols)
        while(r!=0||c!=0){
            require(r>0 && c>0){"Unusable timing path."}
            result.add((r-1) to (c-1))
            when(direction[r*width+c].toInt()){0->{r--;c--};1->r--;2->c--}
        }
        result.reverse();return result
    }

    /** Japanese tokenizer groups incomplete UTF-8 token fragments until the full code point is
     * decodable; text must be valid UTF-8 here. Refuse literal U+FFFD / invalid tails instead of
     * silently discarding or fabricating a replacement. EOT contributes a final tick, not a word. */
    internal fun words(ids:IntArray,probs:FloatArray,path:List<Pair<Int,Int>>,token:(Int)->ByteArray):List<Word>{
        require(ids.size in 1..224 && ids.all{it in 0 until 50257} && probs.size==ids.size && probs.all{it in 0f..1f})
        val ticks=IntArray(ids.size+1){-1}
        var prev=-1 to -1
        for((r,c) in path){
            require(r in ticks.indices && c in 0..1499)
            require(if(prev.first==-1) r==0 && c==0 else r-prev.first in 0..1 && c-prev.second in 0..1 && prev!=(r to c))
            if(ticks[r]<0)ticks[r]=c
            prev=r to c
        }
        require(ticks.all{it>=0})
        val out=mutableListOf<Word>();val pending=ByteArrayOutputStream()
        var first=0
        for((i,id) in ids.withIndex()){
            val bytes=token(id);require((bytes.isNotEmpty() || id==50256)&&bytes.size<=256);pending.write(bytes)
            val s=try{Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(pending.toByteArray())).toString()}
                catch(_:CharacterCodingException){continue}
            require('\uFFFD' !in s){"Ambiguous literal replacement character; no timing."}
            val end=i+1;out+=Word(s,ids.slice(first until end),ticks[first],ticks[end],(first until end).map{probs[it].toDouble()}.average())
            first=end;pending.reset()
        }
        require(first==ids.size){"Incomplete UTF-8 text; no timing."}
        return out
    }
}
