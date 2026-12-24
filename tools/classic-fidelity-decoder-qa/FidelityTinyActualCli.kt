package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

/** Executed twice per window, first from the official MEL to isolate the graph, then
 * from the Android-facing PCM -> JNI frontend. Neither path consumes expected features
 * or expected raw logits in the native decoder. Python files are assertion references. */
internal object FidelityTinyActualCli {
    private fun floats(f: File): FloatArray {
        require(f.length() in 4..4_000_000 && f.length()%4==0L)
        val b=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also { b.get(it) }
    }
    private fun ids(s: String)=if(s=="-") intArrayOf() else s.split(',').map(String::toInt).toIntArray()
    private class Stats(val peakBound: Double, val rmsBound: Double) {
        var worst=0.0; var worstRms=0.0; var n=0L
        fun compare(a: FloatArray,b: FloatArray,label: String) {
            check(a.size==b.size && b.isNotEmpty())
            var p=0.0;var sum=0.0
            for (i in a.indices) { val d=abs(a[i].toDouble()-b[i]);check(d.isFinite());p=maxOf(p,d);sum+=d*d }
            val rms=sqrt(sum/a.size);worst=maxOf(p,worst);worstRms=maxOf(rms,worstRms);n+=a.size
            check(p <= peakBound && rms <= rmsBound) { "$label peak=$p RMS=$rms exceed $peakBound/$rmsBound" }
        }
        override fun toString()="$n floats; maxAbs=$worst worstTensorRMS=$worstRms"
    }
    @JvmStatic fun main(args: Array<String>) {
        val root=File(args.single())
        val policy=StudioFidelityTinyPolicy
        val encoded=Stats(0.015,0.00025);val raw=Stats(0.012,0.0004)
        var paths=0;var rows=0;var masks=0L;var topIds=0;var noSpeech=0.0
        val vocab=policy.vocab
        val encFile=File(root,"encoder.onnx");val encSha=File(root,"encoder.sha").readText().trim()
        val decFile=File(root,"decoder.onnx");val decSha=File(root,"decoder.sha").readText().trim()
        check(runCatching { StudioFidelityTinyDecoder.graphBytes(encFile,encSha,128) }.isFailure)
        check(runCatching { StudioFidelityTinyDecoder.graphBytes(File(root,"encoder.sha"),"0".repeat(64),512) }.isFailure)
        // Compare independent fresh-export hashes and fixed app pins; do not trust a sibling checksum file as authority.
        check(StudioFidelityTinyDecoder.encoderSha==encSha && StudioFidelityTinyDecoder.decoderSha==decSha)
        check(runCatching { StudioFidelityTinyDecoder.use(File(root,"encoder.sha"),decFile) { } }.isFailure)
        StudioFidelityTinyDecoder.use(encFile,decFile) { model ->
            check(runCatching { model.encode(floatArrayOf(0f)) }.isFailure)
            for (case in listOf("speech","quiet-prompt")) {
                val d=File(root,case); val info=File(d,"initial.tsv").readText().trim().split('\t')
                val initial=policy.initial(ids(info[0]));check(initial.contentEquals(ids(info[1])))
                val sot=initial.indexOf(policy.sot);check(sot==info[2].toInt())
                val gmel=floats(File(d,"mel.f32"))
                val nmel=StudioFidelityOpenAiMel.fromPcm(floats(File(d,"pcm.f32"))).window(0)!!.values
                val expectedFeats=floats(File(d,"encoded.f32"))
                for ((path,input) in listOf("pytorch-mel" to gmel,"jni-mel" to nmel)) {
                    val feats=model.encode(input);encoded.compare(feats,expectedFeats,"$case/$path encoder");paths++
                    check(runCatching { model.logits(feats,intArrayOf(-1)) }.isFailure)
                    check(runCatching { model.logits(feats,IntArray(StudioFidelityTinyDecoder.maxPrefix+1)) }.isFailure)
                    var sampled= intArrayOf()
                    for(line in File(d,"rows.tsv").readLines()) {
                        val (label,s,t)=line.split('\t');val natural=label.startsWith("natural")
                        val given=ids(s)
                        if(natural) check(sampled.contentEquals(given)) { "native path diverged before $label" }
                        val suffix=if(natural) sampled else given
                        val ts=initial+suffix
                        val output=model.logits(feats,ts)
                        if(label=="natural0") {
                            val atSot=output.copyOfRange(sot*vocab,(sot+1)*vocab)
                            raw.compare(atSot,floats(File(d,"sot.f32")),"$case/$path sot")
                            val expected=File(d,"nospeech").readText().toDouble()
                            val delta=abs(policy.noSpeechProbability(atSot)-expected)
                            noSpeech=maxOf(noSpeech,delta);check(delta<0.0001) { "no-speech differs: $delta" }
                        }
                        val last=output.copyOfRange(output.size-vocab,output.size)
                        raw.compare(last,floats(File(d,"$label.f32")),"$case/$path $label logits")
                        val filtered=policy.filtered(last,suffix);val mask=File(d,"$label.u8").readBytes()
                        check(mask.size==vocab && mask.indices.all { (mask[it].toInt()==1)==filtered[it].isFinite() }) {
                            "$case/$path $label timestamp/suppression mask differs"
                        }
                        val top=policy.top2(filtered)
                        check(top.contentEquals(ids(t))) { "$case/$path $label got ${top.toList()}, expected $t" }
                        if(natural) sampled+=top[0]
                        masks+=vocab;topIds+=2;rows++
                    }
                    println("TINY_TRACE $case $path first five selected tokens (not a beam transcript): ${sampled.toList()}")
                }
            }
        }
        check(paths==4 && rows>=32 && masks==rows.toLong()*vocab && topIds==2*rows)
        println("VERIFIED_TINY_FORWARD paths=$paths decoderRows=$rows masks=$masks topTwoIds=$topIds maxNoSpeechAbs=$noSpeech")
        println("TINY_ENCODER $encoded");println("TINY_RAW_LOGITS $raw")
    }
}
