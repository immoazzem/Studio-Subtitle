package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

/** Real host pipeline test seam; receives already validated committed-text batch DTW output.
 * This is not UI, a subtitle writer, or a full Faster mode.
 */
internal object StableTimelineCli {
    @JvmStatic fun main(args:Array<String>){
        require(args.size==5)
        val model=File(args[0]);val f=File(args[1]);val geometry=File(args[2]);val batch=File(args[3]);val out=File(args[4])
        require(f.isFile&&f.length() in 4..(120L*16000*4)&&f.length()%4==0L)
        require(geometry.length() in 1..100000L&&batch.length() in 1..8000000L)
        val pcm=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val arr=FloatArray(pcm.remaining()).also{pcm.get(it)}
        val spans=geometry.readLines().map{line->
            val x=line.split('\t');require(x.size==2)
            StudioClassicSpeechMap.Span(x[0].toLong(),x[1].toLong())
        }
        fun ids(s:String)=if(s.isEmpty())emptyList()else s.split(',').map(String::toInt)
        val input=mutableListOf<StudioClassicFasterStableTimeline.Segment>()
        val rows=batch.readLines()
        var i=0
        while(i<rows.size){
            val x=rows[i++].split('\t');require(x.size==4&&x[0]=="S")
            val words=mutableListOf<StudioClassicFasterWordTiming.Word>()
            while(i<rows.size&&rows[i].startsWith("D\t")){
                val w=rows[i++].split('\t');require(w.size==6)
                words+=StudioClassicFasterWordTiming.Word(ids(w[5]),String(Base64.getDecoder().decode(w[1]),Charsets.UTF_8),
                    w[2].toDouble(),w[3].toDouble(),w[4].toDouble())
            }
            require(rows[i++]=="E")
            input+=StudioClassicFasterStableTimeline.Segment(ids(x[3]),words,x[1].toDouble(),x[2].toDouble())
        }
        val probs=StudioStableSileroOrt.scan(model,arr.size.toLong(),{ offset,count->arr.copyOfRange(offset.toInt(),offset.toInt()+count) })
        val buffer=ByteBuffer.allocate(probs.size*4).order(ByteOrder.LITTLE_ENDIAN)
        probs.forEach(buffer::putFloat);out.writeBytes(buffer.array())
        val silence=StudioClassicFasterStableTimeline.maskTimings(arr.size.toLong(),probs)
        val timeline=StudioClassicFasterStableTimeline.process(input,spans,arr.size.toLong(),silence)
        val group=StudioClassicFasterRegroup.apply(timeline,arr.size.toLong())
        fun lineWords(ws:List<StudioClassicFasterWordTiming.Word>)=ws.joinToString(";"){w->
            "${Base64.getEncoder().encodeToString(w.text.toByteArray(Charsets.UTF_8))},${w.ids.joinToString(".")},${w.start},${w.end},${w.confidence}"
        }
        fun emitTimeline(tag:String,segments:List<StudioClassicFasterStableTimeline.Segment>){
            for(s in segments)println("$tag\t${s.start}\t${s.end}\t${s.tokens.joinToString(",")}\t${lineWords(s.words)}")
        }
        silence.forEach { println("M\t${it.start}\t${it.end}") }
        emitTimeline("R",timeline.restored);emitTimeline("O",timeline.ordered);emitTimeline("A",timeline.adjusted);emitTimeline("Z",timeline.omitted)
        for((idx,stage) in group.stages.withIndex()) for(c in stage)println("Q\t$idx\t${lineWords(c.words)}")
        println("F\t${timeline.allTextCovered}\t${timeline.sourceBoundariesValid}\t${group.complete}\t${group.sourceBoundariesValid}")
    }
}
