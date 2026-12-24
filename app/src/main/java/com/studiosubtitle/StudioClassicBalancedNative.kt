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
        dispatch: (String, FloatArray, () -> Unit) -> ByteArray): StudioClassicLongTrial.Packet =
        StudioClassicCacheLease.read(directory,checkCancelled) {
        val snapshot=verifiedPcm(directory,pcm,checkCancelled)
        val payload = dispatch(directory.absolutePath, snapshot, checkCancelled)
        checkCancelled()
        val packet = StudioClassicLongTrial.parsePacket(payload)
        check(!packet.noSpeech) { "Classic Balanced has no skip policy in this decode stage." }
        packet
    }
    
    fun decodeAlignedVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicBalancedAlignment.Result = StudioClassicCacheLease.read(directory,checkCancelled) {
        val snapshot=verifiedPcm(directory,pcm,checkCancelled)
        check(StudioClassicCt2.available) { "Classic Balanced is unavailable in this APK." }
        val payload=nativeDecodeAligned(directory.absolutePath,snapshot,StudioClassicCt2.Control(checkCancelled))
        checkCancelled()
        StudioClassicBalancedAlignment.parse(payload,snapshot.size/160)
    }

    // Separate CTA2 route, guarded exactly like the single-window entry.
    // QA only: model load/verification is one-shot; no persistent long-job session yet.
    fun decodeCommittedVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicCommittedAlignment.Result = StudioClassicCacheLease.read(directory,checkCancelled) {
        val snapshot=verifiedPcm(directory,pcm,checkCancelled)
        check(StudioClassicCt2.available) { "Classic Balanced is unavailable in this APK." }
        val payload=nativeDecodeCommitted(directory.absolutePath,snapshot,StudioClassicCt2.Control(checkCancelled))
        checkCancelled()
        StudioClassicCommittedAlignment.parse(payload,snapshot.size/160)
    }

    // QA-only committed prefix generation and alignment with the full raw hypothesis retained.
    fun decodeCommittedWordsVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicBalancedWords.CommittedResult = StudioClassicCacheLease.read(directory,checkCancelled) {
        val aligned=decodeCommittedVerified(directory,pcm,checkCancelled)
        StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(directory,aligned,checkCancelled)
    }

    /** QA-only persistent model session. Coordinated cache repairs are blocked by
     * the read lease through model close. Caller must still use app-private storage
     * and prevent uncoordinated or cross-process mutation/deletion.
     */
    fun <T> withCommittedSessionVerified(directory: File, checkCancelled: () -> Unit = {},
        block: (StudioClassicBalancedSessionScope.Session) -> T): T =
        StudioClassicCacheLease.read(directory,checkCancelled) {
        checkCancelled()
        check(StudioClassicCt2.available) { "Classic Balanced is unavailable in this APK." }
        StudioClassicBalancedModel.verify(directory,checkCancelled)
        val lookup=StudioClassicBalancedWords.loadVocabulary(File(directory,"vocabulary.txt"),checkCancelled)
        StudioClassicBalancedSessionScope.use(
            open={nativeOpenCommittedSession(directory.absolutePath,StudioClassicCt2.Control(checkCancelled))},
            decode={id,pcm,cancel->nativeDecodeCommittedSession(id,pcm,StudioClassicCt2.Control(cancel))},
            close={id->check(nativeCloseCommittedSession(id)){"Classic Balanced native session did not close."}},
            token=lookup,checkCancelled=checkCancelled,block=block)
    }

    // QA-only native generation + measured words; no job or preset uses this entry.
    fun decodeWordsVerified(directory: File, pcm: FloatArray, checkCancelled: () -> Unit = {}): StudioClassicBalancedWords.Result = StudioClassicCacheLease.read(directory,checkCancelled) {
        val aligned=decodeAlignedVerified(directory,pcm,checkCancelled)
        StudioClassicBalancedWords.mapVerifiedVocabulary(directory,aligned,checkCancelled)
    }

    private fun verifiedPcm(directory: File,pcm: FloatArray,checkCancelled: ()->Unit): FloatArray {
        val snapshot=StudioClassicBalancedSessionScope.snapshotPcm(pcm,checkCancelled)
        StudioClassicBalancedModel.verify(directory, checkCancelled)
        checkCancelled()
        return snapshot
    }

    private external fun nativeOpenCommittedSession(path:String,control:StudioClassicCt2.Control):Long
    private external fun nativeDecodeCommittedSession(id:Long,pcm:FloatArray,control:StudioClassicCt2.Control):ByteArray
    private external fun nativeCloseCommittedSession(id:Long):Boolean
    private external fun nativeDecodeCommitted(path: String, pcm: FloatArray, control: StudioClassicCt2.Control): ByteArray
    private external fun nativeDecodeAligned(path: String, pcm: FloatArray, control: StudioClassicCt2.Control): ByteArray
    private external fun nativeDecode(path: String, pcm: FloatArray, control: StudioClassicCt2.Control): ByteArray
}



