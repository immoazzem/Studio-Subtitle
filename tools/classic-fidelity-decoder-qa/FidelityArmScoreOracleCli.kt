package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Compares the actual ranker's output, never injects normalized oracle scores into its beam. */
internal object FidelityArmScoreOracleCli {
    @Suppress("UNCHECKED_CAST")
    @JvmStatic fun main(args:Array<String>) {
        val d=File(args.single()); val p=StudioFidelityTinyPolicy; val s=StudioFidelityTinyBeam2(1.0)
        val rank=s.javaClass.getDeclaredMethod("bestThree",FloatArray::class.java).apply{isAccessible=true}
        val counts=mutableMapOf<String,Int>(); var rowsTested=0
        File(d,"oracle.tsv").readLines().groupBy{it.substringBefore('\t')}.forEach { (name,lines)->
            val b=ByteBuffer.wrap(File(d,"$name.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            for((at,line) in lines.withIndex()){
                val t=line.split('\t');check(t[1].toInt()==at)
                val row=FloatArray(p.vocab).also(b::get)
                val actual=rank.invoke(s,row) as List<Pair<Int,Float>>
                for(k in 0..2){val id=t[2+k*2].toInt();val lp=t[3+k*2].toFloat()
                    check(actual[k].first==id&&actual[k].second.toRawBits()==lp.toRawBits()){
                        "$name/$at top$k expected=$id/$lp (bits=${lp.toRawBits()}) got=${actual[k]} (bits=${actual[k].second.toRawBits()})"}}
                val max=row[actual[0].first];val norm=-actual[0].second
                val out=ByteBuffer.allocate(row.size*4).order(ByteOrder.LITTLE_ENDIAN)
                row.forEach{out.putFloat((it-max)-norm)}
                val hash=MessageDigest.getInstance("SHA-256").digest(out.array()).joinToString(""){"%02x".format(it)}
                check(hash==t[8]){"Whole filtered log-probability row differs: $name/$at"}
                rowsTested++; val family=if(name.startsWith("filtered"))"target" else if(name.startsWith("hold-speech"))"heldoutSpeech" else "synthetic"
                counts[family]=(counts[family]?:0)+1
            };check(!b.hasRemaining())
        }
        val steps=File(d,"steps.tsv").readLines()
        for((i,line)in steps.withIndex()){
            val b=ByteBuffer.wrap(File(d,"filtered-$i.f32").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val f=s.advance((0..1).map{FloatArray(p.vocab).also(b::get)});val t=line.split('\t')
            check(f.complete==(t[0]=="1")&&f.live.map{it.ids.joinToString(",")}==t.drop(1)){"Beam state mismatch at ${i+1}"}
        }
        val result=s.finalizeSearch();val winner=result.candidates[result.winner].ids
        check(winner.joinToString(",")==File(d,"winner.txt").readText().trim())
        println("STRICT_ARM_BEAM rows=$counts allLogProbs=${rowsTested*p.vocab} maxErrorBits=0 liveStates=${steps.size} winnerIDs=${winner.size}")
    }
}
