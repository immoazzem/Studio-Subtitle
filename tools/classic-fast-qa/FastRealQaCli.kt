package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Host-only actual Fast Semantic + initial ONNX speech packing. */
object FastRealQaCli {
    @JvmStatic fun main(args:Array<String>){
        val model=File(args[0])
        val source=File(args[1])
        require(source.length() in 4..StudioClassicFasterPlan.maxQaSamples*4&&source.length()%4==0L)
        val b=ByteBuffer.wrap(source.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val pcm=FloatArray(b.remaining()/4){b.float}
        val sensitivity=StudioClassicFastPlan.Sensitivity.valueOf(args[2].uppercase())
        val plan=StudioClassicFastPlan.prepare(pcm.size.toLong(),
            {at,n->pcm.copyOfRange(at.toInt(),(at+n).toInt())},model,sensitivity)
        for((i,s) in plan.scenes.withIndex()){
            val g=s.slice
            val wins=s.decoder.windows.map{w->
                val data=plan.materialize(i,w)
                val bytes=ByteBuffer.allocate(data.size*4).order(ByteOrder.LITTLE_ENDIAN)
                data.forEach{bytes.putFloat(it)}
                val crc=CRC32().apply{update(bytes.array())}.value.toString(16).padStart(8,'0')
                "${w.offsetSamples}:${w.sampleCount}:$crc"
            }.joinToString(",").ifEmpty{"-"}
            println("$i|${g.asrOffsetSeconds}|${g.asrEndSeconds}|${g.startSample}|${g.endSample}|$wins")
        }
    }
}
