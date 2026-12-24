package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** Host smoke for the app's real ONNX detector + Faster input. No ASR or subtitle output. */
internal object ClassicFasterRealInputCli {
    @JvmStatic fun main(args:Array<String>) {
        require(args.size == 2) { "Pass the pinned Silero V6 ONNX and a 16 kHz mono little-endian Float32 file." }
        val detector=File(args[0])
        val file = File(args[1])
        require(file.length() in 4..(StudioClassicFasterPlan.maxQaSamples*4) && file.length()%4==0L)
        val b = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val n=b.limit().toLong()
        val read: (Long,Int)->FloatArray = { pos,count ->
            require(pos >= 0 && pos+count <= n)
            FloatArray(count) { b[(pos+it).toInt()] }
        }
        fun produce(batch:Int): StudioClassicFasterPlan.Plan = StudioClassicFasterPlan.scan(n,{ emit ->
            StudioSileroV6Ort.scan(detector,n,read,rowsPerBatch=batch,consume=emit)
        })
        val plan = produce(256)
        check(plan == produce(37)) { "A detector packet boundary changed the planned input." }
        println("source=$n retained=${plan.retainedSamples} windows=${plan.windows.size} batches=${plan.batches.size}")
        for (w in plan.windows) {
            val crc=CRC32()
            for (v in w.materialize(read)) {
                val bits=v.toRawBits()
                for (s in 0..24 step 8) crc.update((bits ushr s) and 255)
            }
            println("${w.offsetSamples}:${w.sampleCount}:${crc.value.toString(16).padStart(8,'0')} ranges=${w.ranges.joinToString { "${it.start}-${it.end}" }}")
        }
    }
}
