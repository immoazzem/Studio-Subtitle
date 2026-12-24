package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import kotlin.math.sqrt

/**
 * QA-only official FireRedVAD 0.0.2 CPU frontend. Kaldi-native-fbank 1.22.3
 * (Apache-2.0) executes in a separate native library; exact official CMVN
 * statistics are loaded from the independently hash-verified 1311-byte asset.
 * No recognition model, alternative VAD, transcription or export fallback.
 */
internal object StudioFidelityFireRedFeatures {
    private const val bins=80
    private const val cmvnBytes=1311
    const val GRAPH_SHA="4b28743468c1b93e3ec4877b1b04000bbc4038d05021ea6bc21585880be58047"
    private val native by lazy { System.loadLibrary("studiosubtitle_firered_fbank"); true }
    private external fun nativeRawFbank(pcm:ShortArray):FloatArray

    /** SoundFile clipped float32 -> PCM_16 WAV: nearest-even signed
     * 32-bit scale, saturated, then arithmetic high 16 bits. This differs
     * from a direct floor below one 32-bit LSB; see libsndfile 1.2.0/1.2.2
     * src/pcm.c, f2les_clip_array. Independent arithmetic, no linked libsndfile. */
    fun pcm16(samples:FloatArray,checkCancelled:()->Unit={}):ShortArray {
        require(samples.size.toLong()<=StudioClassicFidelityPlan.maxQaSamples)
        return ShortArray(samples.size){i->
            if(i%32768==0)checkCancelled()
            val x=samples[i];require(x.isFinite()&&x in -1f..1f){"Invalid normalized mono PCM."}
            (Math.rint(x.toDouble()*2147483648.0).toLong().coerceIn(-2147483648L,2147483647L) shr 16).toShort()
        }.also{checkCancelled()}
    }

    class Cmvn internal constructor(private val means:DoubleArray,private val inverseStd:DoubleArray){
        fun apply(raw:FloatArray,checkCancelled:()->Unit={}):FloatArray{
            require(raw.size%bins==0&&raw.size<=StudioClassicFidelityPlan.frameCount(StudioClassicFidelityPlan.maxQaSamples)*bins)
            return FloatArray(raw.size){i->
                if(i%32768==0)checkCancelled()
                val x=raw[i];require(x.isFinite()){"Invalid native Kaldi feature."}
                val d=i%bins
                // Official NumPy: Float32 Fbank -> Float64 subtract -> Float64
                // multiply -> torch.float32. Do not fuse/normalize earlier.
                ((x.toDouble()-means[d])*inverseStd[d]).toFloat().also{require(it.isFinite())}
            }.also{checkCancelled()}
        }
    }
    fun loadCmvn(file:File,checkCancelled:()->Unit={}):Cmvn{
        checkCancelled()
        val path=file.toPath()
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)==cmvnBytes.toLong()){
            "Missing exact official FireRed CMVN asset."
        }
        val bytes=ByteArray(cmvnBytes)
        Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{input->
            var at=0
            while(at<bytes.size){
                checkCancelled();val n=input.read(bytes,at,bytes.size-at);require(n>0);at+=n
            }
            require(input.read()==-1)
        }
        checkCancelled()
        require(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
            ==StudioFidelityFireRedOrt.CMVN_SHA){"Official FireRed CMVN checksum differs; no fallback."}
        // Exact Kaldi binary matrix DM: NUL B DM space, basic-type int32
        // dimensions 2 x 81, then 162 little-endian IEEE Float64 values.
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        require(byteArrayOf(0,66,68,77,32).all{b.get()==it})
        require(b.get().toInt()==4&&b.int==2&&b.get().toInt()==4&&b.int==81)
        val stats=DoubleArray(162){b.double};require(!b.hasRemaining()&&stats.all(Double::isFinite))
        val count=stats[bins];require(count>=1.0)
        val means=DoubleArray(bins){stats[it]/count}
        val inv=DoubleArray(bins){i->
            1.0/sqrt(maxOf(1e-20,stats[81+i]/count-means[i]*means[i]))
        }
        require(means.all(Double::isFinite)&&inv.all{it.isFinite()&&it>0})
        return Cmvn(means,inv)
    }
    data class Extraction(val frames:Int,val pcm:ShortArray,val rawFbank:FloatArray,val features:FloatArray)
    /** The same native entry used on host and Android. The official VAD
     * postprocessor cannot process zero or one feature frame; fail closed.
     * Cancellation checked around the bounded native feature call. */
    fun extract(samples:FloatArray,cmvnFile:File,checkCancelled:()->Unit={}):Extraction{
        checkCancelled()
        val frames=StudioClassicFidelityPlan.frameCount(samples.size.toLong())
        require(frames>=2){"Incomplete official FireRed feature input; not silence."}
        val cmvn=loadCmvn(cmvnFile,checkCancelled)
        val pcm=pcm16(samples,checkCancelled)
        check(native)
        val raw=nativeRawFbank(pcm)
        checkCancelled()
        require(raw.size==frames*bins){"Native Kaldi frame geometry differs; no pad/truncate."}
        return Extraction(frames,pcm,raw,cmvn.apply(raw,checkCancelled))
    }
    data class Detected(val extraction:Extraction,val probabilities:FloatArray)
    /** Actual QA entry: original normalized PCM -> official native Fbank ->
     * exact CMVN -> exact pinned offline graph probabilities. Never substitute
     * an arbitrary matching-shape detector, and never mark ASR/export ready. */
    fun detectScene(samples:FloatArray,cmvnFile:File,graph:File,checkCancelled:()->Unit={}):Detected{
        val extracted=extract(samples,cmvnFile,checkCancelled)
        val probs=StudioFidelityFireRedOrt.infer(graph,GRAPH_SHA,extracted.features,extracted.frames,checkCancelled)
        return Detected(extracted,probs)
    }
}
