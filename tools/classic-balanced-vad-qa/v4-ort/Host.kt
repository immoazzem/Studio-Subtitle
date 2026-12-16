package com.studiosubtitle
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CancellationException

fun main(args:Array<String>) {
    val (m,infile,n)=args
    val chunk=n.toInt()
    val model=File(m)
    DataOutputStream(System.out.buffered()).use { out ->
        RandomAccessFile(infile,"r").use { f ->
            val size=f.length()/4
            val read:(Long,Int)->FloatArray={ at,count ->
                val bytes=ByteArray(count*4)
                f.seek(at*4)
                f.readFully(bytes)
                FloatArray(count).also { ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
            }
            val spans=mutableListOf<StudioSileroV6Spans.Span>()
            val detector=StudioSileroV6Spans(size,StudioSileroV6Spans.Options(
                threshold=.40,minSpeechMs=100,maxSpeechSeconds=6.0,minSilenceMs=300,padMs=400
            ),emit=spans::add)
            var first = Float.NaN
            val start=System.nanoTime()
            val result=StudioSileroV4TrialOrt.scan(model,size,read,chunk) { _,p ->
                if (first.isNaN()) first = p.first()
                p.forEach(out::writeFloat)
                detector.accept(p)
            }
            val elapsed=System.nanoTime()-start
            detector.finish()
            result.h.forEach(out::writeFloat)
            result.c.forEach(out::writeFloat)
            out.writeInt(spans.size)
            spans.forEach { out.writeLong(it.start);out.writeLong(it.end) }
            out.writeLong(elapsed)
            var reads=0
            check(runCatching {
                StudioSileroV4TrialOrt.scan(model,size,read,1,checkCancelled={
                    if(reads==1) throw CancellationException("QA_CANCEL")
                }) { _,p -> check(p.single().toRawBits() == first.toRawBits()); reads++ }
            }.exceptionOrNull() is CancellationException)
            check(reads==1)
        }
    }
}
