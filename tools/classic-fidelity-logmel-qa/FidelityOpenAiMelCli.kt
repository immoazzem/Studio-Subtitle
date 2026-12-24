package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlin.math.abs

/** Through the same Kotlin → JNI entry as the Android candidate; all references are
 * independently produced by pinned PyTorch and WhisperJAV. Never runs a recognizer. */
internal object FidelityOpenAiMelCli {
    private fun floats(f: File): FloatArray {
        require(f.length() in 4..8388608L && f.length() % 4 == 0L)
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.remaining()/4) { b.float }
    }
    private fun crc(p: FloatArray): String {
        val b=ByteBuffer.allocate(p.size*4).order(ByteOrder.LITTLE_ENDIAN)
        p.forEach { b.putFloat(it) }
        return CRC32().apply { update(b.array()) }.value.toString(16).padStart(8,'0')
    }
    private class Stats {
        var count=0L; var different=0L; var maximum=0.0; var sum=0.0
        fun compare(got: FloatArray, ref: FloatArray, label: String) {
            check(got.size==ref.size)
            var max=0.0; var error=0.0; var mismatch=0
            for (i in got.indices) {
                val delta=abs(got[i].toDouble()-ref[i])
                check(delta.isFinite()) { "$label non-finite comparison at $i" }
                max=maxOf(max,delta); error+=delta
                if(got[i].toRawBits()!=ref[i].toRawBits()) mismatch++
            }
            // Defined before the ARM run. Absolute on normalized log features;
            // zero encoder padding is also checked bitwise below, not by epsilon.
            check(max<=0.0001 && error/got.size<=0.000002) {
                "$label max_abs=$max mean_abs=${error/got.size} differing=$mismatch/${got.size}"
            }
            count+=got.size; different+=mismatch; maximum=maxOf(maximum,max);sum+=error
        }
        override fun toString()="count=$count,different=$different,max_abs=$maximum,mean_abs=${sum/count}"
    }
    @JvmStatic fun main(args: Array<String>) {
        require(args.size==1 || args.size==4)
        val root=File(args[0])
        val full=Stats(); val enc=Stats()
        data class Scene(val pcm: FloatArray, val probs: FloatArray)
        val scenes=mutableMapOf<String,Scene>()
        var groups=0;var direct=0;var windows=0;var zeros=0L
        for (line in File(root,"cases.tsv").readLines()) {
            val fields=line.split('\t'); check(fields.size==8)
            val d=File(root,fields[0]); val samples=fields[1].toInt(); val content=fields[2].toInt()
            val got=if(fields[4]=="-") {
                direct++
                StudioFidelityOpenAiMel.fromPcm(floats(File(d,"pcm.f32")))
            } else {
                check(args.size==4)
                val name=fields[4];val sens=StudioClassicFidelityPlan.Sensitivity.valueOf(fields[5])
                val scene=scenes.getOrPut(name) {
                    val pcm=floats(File(args[1],name))
                    Scene(pcm,StudioFidelityFireRedFeatures.detectScene(pcm,File(args[3]),File(args[2])).probabilities)
                }
                val plan=StudioClassicFidelityPlan.fromProbabilities(scene.pcm.size.toLong(),scene.probs,sens)
                check(!plan.asrReady && !plan.subtitleExportAllowed)
                val g=plan.groups[fields[6].toInt()]
                fun read(at:Long,n:Int)=scene.pcm.copyOfRange(at.toInt(),at.toInt()+n)
                check(g.sampleCount.toInt()==samples && crc(g.materialize(::read))==fields[7]) {
                    "Actual native FireRed → WhisperPro group differs from official upstream: $name $sens"
                }
                groups++
                StudioFidelityOpenAiMel.forGroup(g,::read)
            }
            check(got.samples==samples && got.contentFrames==content && got.paddedFrames==content+3000)
            full.compare(got.values,floats(File(d,"padded.f32")),d.name+" padded")
            if(fields[3]!="-") for((index,spec) in fields[3].split(',').withIndex()) {
                val (seek,end,n)=spec.split(':').map(String::toInt)
                val window=checkNotNull(got.window(seek,end));check(window.seek==seek && window.framesRead==n)
                enc.compare(window.values,floats(File(d,"encoder-$index.f32")),d.name+" encoder "+index)
                for (band in 0 until 80) for (t in n until 3000) {
                    check(window.values[band*3000+t].toRawBits()==0);zeros++
                }
                windows++
            }
            check(got.window(got.contentFrames)==null)
        }
        check(direct==9 && (args.size==1 || groups==38))
        val bad=listOf(Float.NaN,Float.POSITIVE_INFINITY,-1.001f)
        for (x in bad) check(runCatching { StudioFidelityOpenAiMel.fromPcm(floatArrayOf(x)) }.exceptionOrNull() is IllegalArgumentException)
        println("FIDELITY_OPENAI_LOGMEL_PINNED_REFERENCE direct=$direct real_groups=$groups windows=$windows exact_zero_fill=$zeros padded=[$full] encoder=[$enc] asr=false export=false")
    }
}
