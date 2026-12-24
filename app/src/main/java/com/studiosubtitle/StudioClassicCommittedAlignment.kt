package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** CTA2 is opt-in QA only. Raw generation and committed word alignment are separate.
 * No existing CTA1 caller or word mapper may consume this packet as full-text DTW.
 */
internal object StudioClassicCommittedAlignment {
    data class Plan(val text: List<Int>, val pending: List<Int>, val nextFrame: Int, val terminal: Boolean)
    data class Result(val generation: StudioClassicLongTrial.Packet, val frames: Int,
                      val plan: Plan?, val probabilities: List<Float>, val path: List<Pair<Int,Int>>)

    internal fun plan(ids: List<Int>, frames: Int): Plan {
        val timestamp=50364; val eot=50257
        require(frames in 2..3000 && ids.size<=448)
        require(ids.all { it in 0 until eot || it in timestamp..51864 })
        val terminal=ids.size>=2&&ids[ids.lastIndex-1]<timestamp&&ids.last()>=timestamp
        var previous=-1
        ids.forEachIndexed{i,id->
            if(id>=timestamp){
                val at=(id-timestamp)*2
                val limit=frames+if(terminal&&i==ids.lastIndex)StudioClassicSeek.committedTerminalOverhangFrames else 0
                require(at in 0..limit&&at>=previous)
                previous=at
            }
        }
        val cuts=(1 until ids.size).filter{ids[it-1]>=timestamp&&ids[it]>=timestamp}
        if(cuts.isNotEmpty()) {
            var from=0
            for(to in cuts+(if(terminal)listOf(ids.size) else emptyList())) {
                val part=ids.subList(from,to)
                require(part.isNotEmpty()&&part.first()>=timestamp&&part.last()>=timestamp)
                require(part.none{it<eot}||part.last()>part.first())
                from=to
            }
        }
        // Independent Kotlin seek code, not trusting native plan metadata.
        val step=StudioClassicSeek.advanceCommitted(0,frames.toLong(),ids)
        val text=step.segments.flatMap{s->s.tokens.filter{it<eot}}
        val full=ids.filter{it<eot}
        require(text==full.take(text.size)&&step.nextFrame in 1..frames.toLong())
        require(if(terminal)text==full&&step.nextFrame==frames.toLong() else true)
        return Plan(text,full.drop(text.size),step.nextFrame.toInt(),terminal)
    }

    fun parse(bytes: ByteArray, frames: Int): Result {
        fun valid(ok:Boolean)=require(ok){"Invalid Classic Balanced committed alignment payload."}
        valid(frames in 0..3000&&bytes.size in 52..20000)
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        valid(b.int==0x32415443)
        val ctlBytes=b.int; val wireFrames=b.int;val flags=b.int
        val next=b.int; val accepted=b.int;val probCount=b.int;val pairCount=b.int
        valid(ctlBytes in 20..1812&&ctlBytes%4==0&&wireFrames==frames&&flags in setOf(0,1,3)&&
            next in 0..frames&&accepted in 0..443&&probCount in 0..443&&pairCount in 0..1943&&
            b.remaining()==ctlBytes+4*probCount+8*pairCount)
        val ctl=ByteArray(ctlBytes);b.get(ctl)
        val gen=StudioClassicLongTrial.parsePacket(ctl)
        valid(!gen.noSpeech&&gen.capped==(gen.ids.size+4>=448))
        if(gen.capped||frames<2){
            valid(flags==0&&next==0&&accepted==0&&probCount==0&&pairCount==0)
            return Result(gen,frames,null,emptyList(),emptyList())
        }
        val p=plan(gen.ids,frames)
        valid(flags==(1 or (if(p.terminal)2 else 0))&&next==p.nextFrame&&accepted==p.text.size)
        if(accepted==0){
            valid(probCount==0&&pairCount==0)
            return Result(gen,frames,p,emptyList(),emptyList())
        }
        val cols=frames/2
        valid(probCount==accepted&&pairCount in 1..accepted+cols)
        val probs=List(probCount){b.float.also{valid(it.isFinite()&&it in 0f..1f)}}
        val path=ArrayList<Pair<Int,Int>>(pairCount);var prev=0 to 0
        repeat(pairCount){i->
            val r=b.int;val c=b.int
            valid(r in 0..accepted&&c in 0 until cols)
            if(i==0)valid(r==0&&c==0)
            else valid(r-prev.first in 0..1&&c-prev.second in 0..1&&(r!=prev.first||c!=prev.second))
            prev=r to c;path+=prev
        }
        valid(prev==(accepted to cols-1)&&!b.hasRemaining())
        return Result(gen,frames,p,probs,path)
    }
}

