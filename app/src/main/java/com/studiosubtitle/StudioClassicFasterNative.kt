package com.studiosubtitle

import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

/**
 * Opt-in QA-only native Faster entry. No production job, preset, preview,
 * translation or subtitle writer can call this automatically.
 * The same pinned multilingual large-v2 ASR files are reused with exact bundle
 * verification and an in-process cache read lease until native close and word
 * metadata lookup complete. No sequential Balanced or alternate model fallback.
 */
internal object StudioClassicFasterNative {
    /** Explicit stable wire IDs; never use enum ordinal or choose a default. */
    enum class RawSensitivity(val nativeCode:Int){ BALANCED(0), CONSERVATIVE(1), AGGRESSIVE(2) }
    data class SensitivityRawQa(val sensitivity:RawSensitivity,val raw:RawQa)
    data class Prepared(val geometry:StudioClassicFasterPacket.Geometry,val pcm:FloatArray)
    data class RawHypothesis(val bytes:ByteArray,val utf8Text:String?)
    data class RawQa(val packet:StudioClassicFasterPacket.Batch,
                     val compacted:List<StudioClassicFasterWordTiming.Segment>,
                     val hypotheses:List<RawHypothesis> = emptyList())
    fun decodeVerified(directory:File,inputs:List<Prepared>,checkCancelled:()->Unit={}):RawQa =
        decodeVerifiedWith(directory,inputs,checkCancelled){path,offsets,audio,cancel->
            check(StudioClassicCt2.available){"Native Faster QA unavailable in this APK."}
            nativeDecodeAligned(path,offsets,audio,StudioClassicCt2.Control(cancel))
        }

    /** Separate QA-only entry after independent actual cached-model proof for
     * all three profiles. Existing balanced JNI and callers are untouched. No
     * alternate profile, precision, model family or output fallback.
     */
    fun decodeSensitivityVerified(directory:File,inputs:List<Prepared>,sensitivity:RawSensitivity,
                                  checkCancelled:()->Unit={}):SensitivityRawQa {
        val raw=decodeVerifiedWith(directory,inputs,checkCancelled){path,offsets,audio,cancel->
            check(StudioClassicCt2.available){"Native Fast/Faster sensitivity QA unavailable in this APK."}
            nativeDecodeAlignedSensitivity(path,sensitivity.nativeCode,offsets,audio,StudioClassicCt2.Control(cancel))
        }
        checkCancelled()
        return SensitivityRawQa(sensitivity,raw)
    }

    /** Mandatory exact bundle/lease even for an injected test dispatch. */
    internal fun decodeVerifiedWith(directory:File,inputs:List<Prepared>,checkCancelled:()->Unit={},
        dispatch:(String,LongArray,Array<FloatArray>,()->Unit)->ByteArray):RawQa =
        StudioClassicCacheLease.read(directory,checkCancelled){
            val geometry=inputs.map{it.geometry}
            StudioClassicFasterPacket.validateGeometry(geometry,checkCancelled)
            val audio=Array(inputs.size){i->
                checkCancelled()
                val pcm=inputs[i].pcm
                require(pcm.size==geometry[i].sampleCount){"Faster PCM extent differs."}
                val snapshot=FloatArray(pcm.size)
                val block=32768
                var at=0
                while(at<pcm.size){
                    checkCancelled()
                    val end=minOf(at+block,pcm.size)
                    pcm.copyInto(snapshot,at,at,end)
                    for(j in at until end)require(snapshot[j].isFinite()&&snapshot[j] in -1f..1f){"Invalid normalized Faster PCM."}
                    at=end
                }
                snapshot
            }
            val offsets=LongArray(geometry.size){geometry[it].offsetSamples}
            // Identical *weights*, not Balanced's sequential decoder.
            StudioClassicBundleContract.verify(directory,StudioClassicBalancedModel.assets.map{
                StudioClassicBundleContract.Asset(it.name,it.bytes,it.sha256)
            },"Classic Faster shared large-v2",checkCancelled)
            checkCancelled()
            val payload=dispatch(directory.absolutePath,offsets,audio,checkCancelled)
            val packet=StudioClassicFasterPacket.parse(payload,geometry,checkCancelled)
            checkCancelled()
            val lookup=StudioClassicBalancedWords.loadVocabulary(File(directory,"vocabulary.txt"),checkCancelled)
            val hypotheses=rawHypotheses(packet,lookup,checkCancelled)
            val words=timed(packet,lookup,checkCancelled)
            checkCancelled()
            RawQa(packet,words,hypotheses)
        }

    /** Exact existing vocabulary bytes for all generated text IDs, including
     * deferred IDs. Incomplete UTF-8 is represented explicitly, never replaced
     * with inferred characters; byte/token diagnostics survive in the QA record.
     */
    internal fun rawHypotheses(packet:StudioClassicFasterPacket.Batch,lookup:(Int)->ByteArray,
                               checkCancelled:()->Unit={}):List<RawHypothesis> = packet.rows.map{row->
        checkCancelled()
        val out=ByteArrayOutputStream()
        for(id in row.rawIds.filter{it<50257}){
            checkCancelled();val b=lookup(id)
            require(b.size<=65536-out.size()){"Raw Faster token bytes exceed the bounded diagnostic."}
            out.write(b)
        }
        val bytes=out.toByteArray()
        val text=try{Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()}
            catch(_:CharacterCodingException){null}
        RawHypothesis(bytes,text)
    }

    /** Host QA seam; no unverified model inference or file access. */
    internal fun timed(packet:StudioClassicFasterPacket.Batch,lookup:(Int)->ByteArray,checkCancelled:()->Unit={}):
        List<StudioClassicFasterWordTiming.Segment>{
        var last=0.0
        val words=mutableListOf<StudioClassicFasterWordTiming.Segment>()
        for(row in packet.rows){
            checkCancelled()
            val out=StudioClassicFasterWordTiming.timed(row.input,last,lookup,checkCancelled)
            last=out.lastSpeechTimestamp
            words+=out.segments
        }
        checkCancelled()
        return words.toList()
    }

    private external fun nativeDecodeAligned(path:String,offsets:LongArray,packed:Array<FloatArray>,
        control:StudioClassicCt2.Control):ByteArray
    private external fun nativeDecodeAlignedSensitivity(path:String,sensitivity:Int,offsets:LongArray,
        packed:Array<FloatArray>,control:StudioClassicCt2.Control):ByteArray
}
