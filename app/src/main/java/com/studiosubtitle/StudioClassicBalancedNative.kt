package com.studiosubtitle

import java.io.File

/** Opt-in QA decode stage; no Studio job, preset, preview or subtitle export invokes this.
 * The caller supplies the app-private immutable directory from prepareBalancedForQa.
 */
internal object StudioClassicBalancedNative {
    fun decodeVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicLongTrial.Packet =
        decodeVerifiedWith(directory, pcm, checkCancelled) { path, samples, cancel ->
            check(StudioClassicCt2.available) { "Classic Balanced is unavailable in this APK." }
            nativeDecode(path, samples, StudioClassicCt2.Control(cancel))
        }

    // This seam can replace only the decoder in host logic tests; the real pinned
    // manifest verification is mandatory even for an injected dispatch.
    internal fun decodeVerifiedWith(directory: File, pcm: FloatArray, checkCancelled: () -> Unit,
        dispatch: (String, FloatArray, () -> Unit) -> ByteArray): StudioClassicLongTrial.Packet {
        val snapshot=verifiedPcm(directory,pcm,checkCancelled)
        val payload = dispatch(directory.absolutePath, snapshot, checkCancelled)
        checkCancelled()
        val packet = StudioClassicLongTrial.parsePacket(payload)
        check(!packet.noSpeech) { "Classic Balanced has no skip policy in this decode stage." }
        return packet
    }
    
    fun decodeAlignedVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicBalancedAlignment.Result {
        val snapshot=verifiedPcm(directory,pcm,checkCancelled)
        check(StudioClassicCt2.available) { "Classic Balanced is unavailable in this APK." }
        val payload=nativeDecodeAligned(directory.absolutePath,snapshot,StudioClassicCt2.Control(checkCancelled))
        checkCancelled()
        return StudioClassicBalancedAlignment.parse(payload,snapshot.size/160)
    }

    // Separate CTA2 route, guarded exactly like the single-window entry.
    // QA only: model load/verification is one-shot; no persistent long-job session yet.
    fun decodeCommittedVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicCommittedAlignment.Result {
        val snapshot=verifiedPcm(directory,pcm,checkCancelled)
        check(StudioClassicCt2.available) { "Classic Balanced is unavailable in this APK." }
        val payload=nativeDecodeCommitted(directory.absolutePath,snapshot,StudioClassicCt2.Control(checkCancelled))
        checkCancelled()
        return StudioClassicCommittedAlignment.parse(payload,snapshot.size/160)
    }

    // QA-only committed prefix generation and alignment with the full raw hypothesis retained.
    fun decodeCommittedWordsVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicBalancedWords.CommittedResult {
        val aligned=decodeCommittedVerified(directory,pcm,checkCancelled)
        return StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(directory,aligned,checkCancelled)
    }

    // QA-only native generation + measured words; no job or preset uses this entry.
    fun decodeWordsVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicBalancedWords.Result {
        val aligned=decodeAlignedVerified(directory,pcm,checkCancelled)
        return StudioClassicBalancedWords.mapVerifiedVocabulary(directory,aligned,checkCancelled)
    }

    private fun verifiedPcm(directory: File,pcm: FloatArray,checkCancelled: ()->Unit): FloatArray {
        checkCancelled()
        require(pcm.size in 16..480_000) { "Classic Balanced PCM must fit one 30-second window." }
        val snapshot = pcm.copyOf()
        snapshot.forEachIndexed { i, sample ->
            if (i and 4095 == 0) checkCancelled()
            require(sample.isFinite() && sample in -1f..1f) { "Invalid normalized Classic Balanced PCM." }
        }
        StudioClassicBalancedModel.verify(directory, checkCancelled)
        checkCancelled()
        return snapshot
    }

    private external fun nativeDecodeCommitted(path: String, pcm: FloatArray, control: StudioClassicCt2.Control): ByteArray
    private external fun nativeDecodeAligned(path: String, pcm: FloatArray, control: StudioClassicCt2.Control): ByteArray
    private external fun nativeDecode(path: String, pcm: FloatArray, control: StudioClassicCt2.Control): ByteArray
}


