package com.studiosubtitle

import kotlin.math.exp
import kotlin.math.ln

/**
 * Debug-only, single-window Fidelity diagnostic. Width=2, T=0, no length penalty.
 * Port of OpenAI Whisper's MIT BeamSearchDecoder / MaximumLikelihoodRanker at
 * 5f86d1d86363843179951550570367b37c5d6f78. See tools/classic-fidelity-decoder-qa.
 * Candidate IDs omit the identical initial prompt and final EOT; EOT's probability
 * IS charged for naturally finished paths, but never for padding in finalize.
 */
internal class StudioFidelityTinyBeam2(patience:Double) {
    data class Hyp(val ids:List<Int>,val sum:Float)
    data class Frame(val live:List<Hyp>,val sources:List<Int>,val finished:List<Hyp>,val complete:Boolean)
    data class Result(val candidates:List<Hyp>,val winner:Int,val avgLogprob:Double,val padded:Int)
    data class Recognition(val result:Result,val frames:Int,val natural:Boolean,val noSpeech:Double)
    private data class Choice(val ids:List<Int>,val sum:Float,val source:Int)
    private val policy=StudioFidelityTinyPolicy
    init { require(patience==1.0 || patience==1.2) } // round(2 * 1.0) == round(2 * 1.2) == 2.
    private var current=listOf(Hyp(emptyList(),0f),Hyp(emptyList(),0f))
    private val history=linkedMapOf<List<Int>,Hyp>()
    private var rounds=0
    private var closed=false

    /** The provider already applied the official filters; values here are logits, not pre-normalized scores. */
    private fun bestThree(row:FloatArray):List<Pair<Int,Float>> {
        require(row.size==policy.vocab)
        val top=IntArray(4){-1}
        for(i in row.indices){
            val v=row[i]
            if(v==Float.NEGATIVE_INFINITY)continue
            require(v.isFinite())
            for(k in top.indices) if(top[k]<0 || v>row[top[k]]) {
                for(j in top.lastIndex downTo k+1)top[j]=top[j-1]
                top[k]=i;break
            }
        }
        // PyTorch's topk does not guarantee tied indices. Don't invent a tie-break rule,
        // including an impossible (-Inf) candidate needed to pad a short row.
        require(top[2]>=0){"Insufficient finite candidates; no beam result."}
        val max=row[top[0]]
        var norm=0.0
        for(v in row) if(v.isFinite())norm+=exp((v-max).toDouble())
        // FP32 score accumulation like upstream; compare cumulative scores numerically in the oracle.
        val lognorm=ln(norm).toFloat()
        val lp=top.map{token->if(token<0)Float.NEGATIVE_INFINITY else (row[token]-max)-lognorm}
        // PyTorch calls topk AFTER FP32 log_softmax. Distinct raw logits can tie after rounding.
        require((1..3).all{lp[it-1]>lp[it]}){"Ambiguous FP32 ranked candidates; no beam result."}
        return (0..2).map{i->top[i] to lp[i]}
    }
    fun advance(rows:List<FloatArray>):Frame {
        check(!closed && history.size<2);require(rows.size==2)
        val options=linkedMapOf<List<Int>,Choice>()
        for ((j,hyp) in current.withIndex()) for((token,lp) in bestThree(rows[j])){
            val seq=hyp.ids+token
            options[seq]=Choice(seq,hyp.sum+lp,j)
        }
        val live=mutableListOf<Hyp>();val parents=mutableListOf<Int>()
        for(c in options.values.sortedByDescending{it.sum}) {
            if(c.ids.last()==policy.eot){
                val ids=c.ids.dropLast(1)
                require(ids.isNotEmpty())
                if(history.size<2)history[ids]=Hyp(ids,c.sum)
            } else {
                live+=Hyp(c.ids,c.sum);parents+=c.source
                if(live.size==2)break
            }
        }
        check(live.size==2);current=live.toList();rounds++
        return Frame(current,parents.toList(),history.values.toList(),history.size>=2)
    }
    fun finalizeSearch():Result {
        check(rounds>0 && !closed);closed=true
        val finished=LinkedHashMap(history);val before=finished.size
        // np.argsort on two elements, then reverse: equal scores choose index 1 first.
        for(i in current.indices.reversed().sortedByDescending{current[it].sum}) {
            if(finished.size==2)break
            val h=current[i];finished[h.ids]=h
        }
        val candidates=finished.values.toList();check(candidates.size==2)
        val winner=candidates.indices.maxByOrNull {i->val h=candidates[i];h.sum.toDouble()/h.ids.size}!!
        val h=candidates[winner]
        return Result(candidates,winner,h.sum.toDouble()/(h.ids.size+1),candidates.size-before)
    }
    companion object {
        /** With no explicit diagnostic sample limit, a runtime-bound hit must NOT pretend to be a transcript. */
        fun recognize(model:StudioFidelityTinyDecoder.Graphs,features:FloatArray,prompt:IntArray,patience:Double,
                      sampleLimit:Int?=null, onFrame:(Frame)->Unit={}):Recognition {
            val p=StudioFidelityTinyPolicy;val initial=p.initial(prompt);val sot=initial.indexOf(p.sot)
            val bound=minOf(224,StudioFidelityTinyDecoder.maxPrefix-initial.size+1) // Whisper Tiny sample_len = n_text_ctx / 2
            require(bound>0 && (sampleLimit==null || sampleLimit in 1..bound))
            val search=StudioFidelityTinyBeam2(patience);val limit=sampleLimit?:bound
            var ns=Double.NaN
            for (i in 0 until limit){
                val cache=mutableMapOf<List<Int>,FloatArray>()
                val rows=search.current.map { h->cache.getOrPut(h.ids) {
                    val raw=model.logits(features,initial+h.ids.toIntArray())
                    if(i==0) ns=p.noSpeechProbability(raw.copyOfRange(sot*p.vocab,(sot+1)*p.vocab))
                    p.filtered(raw.copyOfRange(raw.size-p.vocab,raw.size),h.ids.toIntArray())
                } }
                val frame=search.advance(rows);onFrame(frame)
                if(frame.complete || i+1==limit && sampleLimit!=null) {
                    return Recognition(search.finalizeSearch(),i+1,frame.complete,ns)
                }
            }
            error("Tiny QA prefix bound reached before natural completion; no beam result.")
        }
    }
}
