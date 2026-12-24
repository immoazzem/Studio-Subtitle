package com.studiosubtitle

import java.io.File
import java.util.Base64

/** Actual cached host QA wire reader, not JNI or app export. ASR model bundle is
 * SHA-verified by the enclosing cache-only workflow before the native CLI runs. */
internal object FasterPacketActualCli {
    @JvmStatic fun main(args:Array<String>){
        require(args.size in 3..10)
        val model=File(args[0]);val packetFile=File(args[1])
        require(packetFile.isFile&&packetFile.length() in 16..StudioClassicFasterPacket.maxBytes.toLong())
        var offset=0L
        val geometry=args.drop(2).map{p->
            val f=File(p);require(f.isFile&&f.length() in 4..480000L*4&&f.length()%4==0L)
            val n=(f.length()/4).toInt()
            StudioClassicFasterPacket.Geometry(offset,n).also{offset+=n}
        }
        val batch=StudioClassicFasterPacket.parse(packetFile.readBytes(),geometry)
        for(r in batch.rows){
            println("R\t${r.geometry.offsetSamples}\t${r.geometry.sampleCount}\t${r.score}\t${r.avgLogprob}\t${r.noSpeechProbability}\t${r.input.seekFrame}\t${r.input.frames}")
            println("I\t${r.rawIds.joinToString(",")}")
            println("C\t${r.input.text.joinToString(",")}")
            println("U\t${r.deferredText.joinToString(",")}")
            for(s in r.input.segments)println("S\t${s.start}\t${s.end}\t${s.tokens.joinToString(",")}")
            println("P\t${r.input.probabilities.joinToString(",")}")
            println("A\t${r.input.path.joinToString(";"){(a,b)->"$a,$b"}}")
            println("E")
        }
        val lookup=StudioClassicBalancedWords.loadVocabulary(File(model,"vocabulary.txt"))
        val timed=StudioClassicFasterNative.timed(batch,lookup)
        for(s in timed){
            println("Y\t${s.start}\t${s.end}")
            for(w in s.words)println("D\t${Base64.getEncoder().encodeToString(w.text.toByteArray(Charsets.UTF_8))}\t${w.start}\t${w.end}\t${w.confidence}\t${w.ids.joinToString(",")}")
            println("Z")
        }
        println("F\t${batch.allCommitted}")
    }
}
