package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Strict CTA1 wire decoder. Carries raw CT2 DTW coordinates, not subtitle cues. */
internal object StudioClassicBalancedAlignment {
    data class Result(val generation: StudioClassicLongTrial.Packet,
        val probabilities: List<Float>, val path: List<Pair<Int, Int>>)
    fun parse(bytes: ByteArray, frames: Int): Result {
        fun valid(ok: Boolean) = require(ok) { "Invalid Classic Balanced alignment payload." }
        valid(frames in 0..3000 && bytes.size in 36..20000)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        valid(b.int == 0x31415443)
        val ctlBytes=b.int; val probCount=b.int; val pairCount=b.int
        valid(ctlBytes in 20..1812 && ctlBytes % 4 == 0 && probCount in 0..443 && pairCount in 0..1943 &&
            b.remaining()==ctlBytes+4*probCount+8*pairCount)
        val ctl=ByteArray(ctlBytes); b.get(ctl)
        val gen=StudioClassicLongTrial.parsePacket(ctl)
        valid(!gen.noSpeech && gen.capped==(gen.ids.size+4>=448))
        val n=gen.ids.count { it <50257 }; val cols=frames/2
        val absent=gen.capped||n==0||cols==0
        if(absent) {
            valid(probCount==0&&pairCount==0)
            return Result(gen,emptyList(),emptyList())
        }
        valid(probCount==n&&pairCount in 1..n+cols)
        val probs=List(probCount){b.float.also { valid(it.isFinite()&&it in 0f..1f) }}
        val path=ArrayList<Pair<Int,Int>>(pairCount)
        var prev=0 to 0
        repeat(pairCount){i->
            val row=b.int;val col=b.int
            valid(row in 0..n && col in 0 until cols)
            if(i==0) valid(row==0&&col==0)
            else valid(row-prev.first in 0..1&&col-prev.second in 0..1&&(row!=prev.first||col!=prev.second))
            prev=row to col;path+=prev
        }
        valid(prev==(n to cols-1))
        return Result(gen,probs,path)
    }
}
