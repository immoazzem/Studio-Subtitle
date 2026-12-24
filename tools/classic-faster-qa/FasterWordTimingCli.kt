package com.studiosubtitle

import java.io.File
import java.util.Base64

/** Host-only word grouping/timing oracle seam. No app UI/JNI export and no subtitle saving. */
internal object FasterWordTimingCli {
    @JvmStatic fun main(args:Array<String>){
        require(args.size==2)
        val source=File(args[1]);require(source.length() in 1..8_000_000L)
        val lookup=StudioClassicBalancedWords.loadVocabulary(File(args[0],"vocabulary.txt"))
        val lines=source.readLines()
        fun ints(s:String)=if(s.isEmpty())emptyList()else s.split(',').map(String::toInt)
        fun floats(s:String)=if(s.isEmpty())emptyList()else s.split(',').map(String::toFloat)
        var i=0;var window=0;var lastSpeech=0.0
        fun row(tag:String): List<String> {
            val x=lines[i++].split('\t')
            require(x[0]==tag)
            return x
        }
        while(i<lines.size){
            require(window<8)
            val w=row("W");require(w.size==3)
            val text=ints(row("T")[1])
            val probs=floats(row("P")[1])
            val a=row("A")[1]
            val path=if(a.isEmpty())emptyList()else a.split(';').map { pair ->
                val (r,c)=pair.split(',').map(String::toInt);r to c
            }
            val raw=mutableListOf<StudioClassicFasterWordTiming.RawSegment>()
            while(lines[i].startsWith("S\t")){
                val seg=row("S");require(seg.size==4)
                raw+=StudioClassicFasterWordTiming.RawSegment(ints(seg[3]),seg[1].toDouble(),seg[2].toDouble())
            }
            require(row("E").size==1)
            val result=StudioClassicFasterWordTiming.timed(StudioClassicFasterWordTiming.Input(w[1].toLong(),w[2].toInt(),
                raw,text,probs,path),lastSpeech,lookup)
            lastSpeech=result.lastSpeechTimestamp
            println("W\t$window\t$lastSpeech")
            for((idx,s) in result.segments.withIndex()){
                println("S\t$idx\t${s.start}\t${s.end}")
                for(word in s.words){
                    val encoded=Base64.getEncoder().encodeToString(word.text.toByteArray(Charsets.UTF_8))
                    println("D\t$encoded\t${word.start}\t${word.end}\t${word.confidence}\t${word.ids.joinToString(",")}")
                }
            }
            println("E");window++
        }
        require(window>0)
    }
}
