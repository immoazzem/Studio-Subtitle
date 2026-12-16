package com.studiosubtitle

import android.os.Debug
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CancellationException

object V4Art {
    @JvmStatic fun main(args:Array<String>) {
        val root=File(args.single())
        val source=File(root,"neutral-ja.f32").readBytes()
        check(source.size==576_000)
        check(MessageDigest.getInstance("SHA-256").digest(source).joinToString("") { "%02x".format(it.toInt() and 255) }==
            "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd")
        // Same 1 s/clip/1 s neutral input used by the independent pinned Python oracle.
        val pcm=FloatArray(176_000)
        ByteBuffer.wrap(source).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm,16_000,144_000)
        val model=File(root,"v4.onnx")
        val read:(Long,Int)->FloatArray={ at,count ->
            check(at>=0 && count in 0..65_536 && at+count<=pcm.size)
            pcm.copyOfRange(at.toInt(),at.toInt()+count)
        }
        val modes=DesktopBalancedVadDefaults.Sensitivity.entries
        val expects=File(root,"expected.txt").readLines()
        check(expects.size==modes.size)
        val spans=modes.map { mutableListOf<StudioSileroV6Spans.Span>() }
        val streams=modes.mapIndexed { i,mode -> StudioSileroV6Spans(pcm.size.toLong(),
            DesktopBalancedVadDefaults.resolve(mode),emit=spans[i]::add) }
        val first=mutableListOf<Float>()
        val start=System.nanoTime()
        val state=StudioSileroV4TrialOrt.scan(model,pcm.size.toLong(),read,32) { at,probs ->
            check(at==first.size.toLong())
            first.addAll(probs.toList())
            streams.forEach { it.accept(probs) }
        }
        val scanMillis=(System.nanoTime()-start)/1_000_000
        streams.forEach { it.finish() }
        check(first.size==344)
        for(i in modes.indices) {
            check(spans[i].joinToString(";") { "${it.start}:${it.end}" }==expects[i])
            println("V4_SPANS $i ${spans[i].size} ${spans[i].sumOf { it.end-it.start }}")
        }
        // Same Android process, fresh ORT session/state, different block size.
        var resetFrames=0
        val reset=StudioSileroV4TrialOrt.scan(model,pcm.size.toLong(),read,1) { at,probs ->
            check(at==resetFrames.toLong() && probs.single().toRawBits()==first[resetFrames].toRawBits())
            resetFrames++
        }
        check(resetFrames==first.size && reset.h.contentEquals(state.h) && reset.c.contentEquals(state.c))
        var emitted=0
        val stopped=runCatching {
            StudioSileroV4TrialOrt.scan(model,pcm.size.toLong(),read,1,checkCancelled={
                if(emitted>0) throw CancellationException("V4_QA_STOP")
            }) { _,p -> emitted+=p.size }
        }
        check(emitted==1 && stopped.exceptionOrNull() is CancellationException)
        val m=Debug.MemoryInfo()
        Debug.getMemoryInfo(m)
        println("V4_TELEMETRY $scanMillis ${m.totalPss}")
        println("STUDIO_SILERO_V4_ANDROID_ART_PASS")
    }
}
