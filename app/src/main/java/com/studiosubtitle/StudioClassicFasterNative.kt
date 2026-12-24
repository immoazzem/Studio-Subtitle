package com.studiosubtitle

import java.io.File

/**
 * Opt-in QA-only native Faster entry. No production job, preset, preview,
 * translation or subtitle writer can call this automatically.
 * The same pinned multilingual large-v2 ASR files are reused with exact bundle
 * verification and an in-process cache read lease until native close and word
 * metadata lookup complete. No sequential Balanced or alternate model fallback.
 */
internal object StudioClassicFasterNative {
    data class Prepared(val geometry:StudioClassicFasterPacket.Geometry,val pcm:FloatArray)
    data class RawQa(val packet:StudioClassicFasterPacket.Batch,
                     val compacted:List<StudioClassicFasterWordTiming.Segment>)
    fun decodeVerified(directory:File,inputs:List<Prepared>,checkCancelled:()->Unit={}):RawQa =
        decodeVerifiedWith(directory,inputs,checkCancelled){path,offsets,audio,cancel->
            check(StudioClassicCt2.available){"Native Faster QA unavailable in this APK."}
            nativeDecodeAligned(path,offsets,audio,StudioClassicCt2.Control(cancel))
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
            val words=timed(packet,lookup,checkCancelled)
            checkCancelled()
            RawQa(packet,words)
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
}
