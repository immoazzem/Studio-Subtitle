package com.studiosubtitle

import android.os.Debug
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.CancellationException

/** Standalone x86 ART probe, not an Activity or product entry. Never persists subtitle text. */
object ClassicLongArt {
    @JvmStatic fun main(args: Array<String>) {
        val root = File(args.single())
        System.load(File(root,"libtrial_ct2.so").absolutePath)
        val neutral = File(root,"neutral-ja.f32").readBytes()
        check(MessageDigest.getInstance("SHA-256").digest(neutral).joinToString("") { "%02x".format(it.toInt() and 255) } ==
            "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd")
        val model = File(root,"model")
        StudioClassicCt2Model.verify(model)
        val pcm = File(root,"trial-source.tmp")
        val compressed = File(root,"trial-speech.tmp")
        val api = StudioClassicTrialNative()
        val noCancel = StudioClassicTrialNative.Control {}
        var id = 0L
        fun pss(label: String) {
            val m=Debug.MemoryInfo()
            Debug.getMemoryInfo(m)
            println("CLASSIC_LONG_PSS_KIB $label ${m.totalPss}")
        }
        try {
            pss("before")
            pcm.outputStream().buffered().use { o ->
                o.write(ByteArray(16000*4))
                repeat(8) { i -> o.write(neutral); o.write(ByteArray(16000*4*(2+i%2))) }
            }
            val samples=pcm.length()/4
            check(samples==93L*16000)
            val spans=mutableListOf<StudioClassicSpeechMap.Span>()
            RandomAccessFile(pcm,"r").use { f ->
                val read:(Long,Int)->FloatArray={ at,n ->
                    f.seek(at*4)
                    val b=ByteArray(n*4).also(f::readFully)
                    FloatArray(n).also { ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it) }
                }
                val detector=StudioSileroV6Spans(samples,StudioSileroV6Spans.Options(minSilenceMs=400,padMs=100)){
                    spans += StudioClassicSpeechMap.Span(it.start,it.end)
                }
                StudioSileroV6TrialOrt.scan(File(root,"silero.onnx"),samples,read){_,prob-> detector.accept(prob) }
                detector.finish()
                val map=StudioClassicSpeechMap(spans,samples)
                check(spans.size==8 && map.samples==944128L)
                compressed.outputStream().buffered().use { out ->
                    var at=0L
                    while(at<map.samples){
                        val n=minOf(32768L,map.samples-at).toInt()
                        val b=ByteBuffer.allocate(n*4).order(ByteOrder.LITTLE_ENDIAN)
                        b.asFloatBuffer().put(map.read(at,n,read))
                        out.write(b.array());at+=n
                    }
                }
                pss("after_ort_closed")
                ParcelFileDescriptor.open(compressed,ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    id=api.open(model.absolutePath,fd.fd,map.samples.toInt(),noCancel)
                }
                val total=map.samples/160
                var cursor=0L
                var windows=0
                var retries=0
                var first=-1L
                var last=-1L
                var previousEnd=0L
                var cues=0
                while(cursor<total){
                    check(++windows<=20)
                    val packet=StudioClassicLongTrial.parsePacket(api.decode(id,cursor,minOf(total-cursor,3000).toInt(),noCancel))
                    check(!packet.capped)
                    val step=StudioClassicSeek.advance(cursor,total,packet.ids,packet.noSpeech)
                    check(step.segments.all { it.timing==StudioClassicSeek.Timing.MEASURED })
                    val covered=step.segments.sumOf { segment -> segment.tokens.count { it<50257 } }
                    if(covered<packet.ids.count { it<50257 }) check(step.retryTail)
                    if(step.retryTail) retries++
                    for(s in step.segments){
                        val start=map.originalSample(s.startFrame*160,false)
                        val end=map.originalSample(s.endFrame*160,true)
                        val text=api.text(id,s.tokens.filter{it<50257}.toIntArray())
                        check(Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(text)).toString().isNotBlank())
                        check(start>=previousEnd && end>start && end<=samples)
                        if(first<0)first=start
                        last=start
                        previousEnd=end;cues++
                    }
                    cursor=step.nextFrame
                    pss("decoder_window_$windows")
                }
                check(windows>1 && retries>0 && cues>=2 && first in 0..240000 && last>640000)
                println("CLASSIC_LONG_MEASURED_HOSTLIKE frames=$total windows=$windows retries=$retries cues=$cues first_sample=$first last_sample=$last")
                var canceled=false
                val wouldSave=File(root,"unexpected-canceled-output")
                check(!wouldSave.exists())
                try {
                    api.decode(id,0,3000,StudioClassicTrialNative.Control { throw CancellationException("fixture") })
                    error("Cancellation did not propagate before any save")
                } catch (_: CancellationException) { canceled=true }
                check(canceled && !wouldSave.exists())
            }
            check(api.close(id));id=0
            println("CT2_CLASSIC_LONG_ANDROID_ART_PCM_PASS")
        } finally {
            if(id!=0L) api.close(id)
            pcm.delete();compressed.delete()
        }
    }
}
