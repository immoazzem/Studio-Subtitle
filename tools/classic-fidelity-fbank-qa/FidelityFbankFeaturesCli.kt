package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal object FidelityFbankFeaturesCli {
    internal fun floats(file:File):FloatArray{
        require(file.length()%4==0L&&file.length() in 4..(8L*1024*1024))
        val b=ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.remaining()/4){b.float}
    }
    internal fun shorts(file:File):ShortArray {
        require(file.length()%2==0L&&file.length() in 2..(4L*1024*1024))
        val b=ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return ShortArray(b.remaining()/2){b.short}
    }
    internal fun compare(a:FloatArray,b:FloatArray,label:String,bound:Double):Double{
        check(a.size==b.size&&a.isNotEmpty())
        var max=0.0;var unequal=0
        for(i in a.indices){check(a[i].isFinite()&&b[i].isFinite());max=maxOf(max,abs(a[i].toDouble()-b[i].toDouble()));if(a[i].toRawBits()!=b[i].toRawBits())unequal++}
        println("FIRERED_FBANK_COMPARE $label values=${a.size} bit_differences=$unequal max_abs=$max")
        check(max<=bound){"$label exceeds reference tolerance $bound: $max"}
        return max
    }
    @JvmStatic fun main(args:Array<String>){
        require(args.size==2)
        val root=File(args[0]);val cmvn=File(args[1]);var frames=0;var maxRaw=0.0;var maxNorm=0.0
        for(name in File(root,"cases.txt").readLines()){
            val d=File(root,name)
            val x=StudioFidelityFireRedFeatures.extract(floats(File(d,"source.f32")),cmvn)
            check(x.pcm.contentEquals(shorts(File(d,"pcm.i16")))){"Official PCM16 reference differs $name"}
            // Acceptance limits reflect single-precision upstream native arithmetic,
            // not fixture-specific changes: strict PCM and shape, small error,
            // actual model masks/timelines are independently checked separately.
            maxRaw=maxOf(maxRaw,compare(x.rawFbank,floats(File(d,"raw.f32")),"$name raw",1e-4))
            maxNorm=maxOf(maxNorm,compare(x.features,floats(File(d,"normalized.f32")),"$name normalized",3e-5))
            // Isolate CMVN: if fed the same official raw F32, require exact bits.
            val officialRaw=floats(File(d,"raw.f32"))
            val officialNorm=floats(File(d,"normalized.f32"))
            check(StudioFidelityFireRedFeatures.loadCmvn(cmvn).apply(officialRaw).map{it.toRawBits()}==officialNorm.map{it.toRawBits()}){"CMVN bit mismatch"}
            frames+=x.frames
        }
        check(frames==9904)
        println("FIDELITY_FBANK_NATIVE_COMPLETE frames=$frames max_raw=$maxRaw max_normalized=$maxNorm exact_pcm16=true exact_cmvn_on_same_raw=true")
    }
}
