package com.studiosubtitle

import java.io.InputStream
import java.security.MessageDigest

/**
 * Candidate-only full media identity. Not yet selected by the picker, batch or history UI.
 * An old weak identity is never an alias of a versioned full-content identity.
 */
internal object StudioMediaIdentity {
    enum class Kind { LEGACY_METADATA, STRONG_FULL }
    data class Result(val key: String, val kind: Kind, val contentBytes: Long?)
    sealed class Extent {
        /** Explicit AssetFileDescriptor slice, which can have bytes beyond its end. */
        data class Slice(val bytes: Long) : Extent()
        /** Whole stream expected to end at this claimed byte count. */
        data class Whole(val bytes: Long) : Extent()
        object Unknown : Extent()
    }

    fun hasUsableModified(value: String?): Boolean = (value?.toLongOrNull() ?: 0L) > 0L

    fun legacy(key: String) = Result(key, Kind.LEGACY_METADATA, null)

    fun extent(declaredLength: Long, observedLength: Long, reportedSize: String?, startOffset: Long): Extent {
        require(startOffset >= 0) { "Invalid media descriptor offset." }
        if (declaredLength >= 0) return Extent.Slice(declaredLength)
        check(startOffset == 0L) { "Cannot bound media with an unknown slice length." }
        // An explicit slice takes priority over whole-file metadata. Without a slice,
        // inconsistent positive sizes do not establish a complete source identity.
        val reported = reportedSize?.toLongOrNull()?.takeIf { it > 0L }
        val observed = observedLength.takeIf { it >= 0L }
        check(reported == null || observed == null || reported == observed) { "Media length changed or disagrees with its provider." }
        return (observed ?: reported)?.let { Extent.Whole(it) } ?: Extent.Unknown
    }

    /**
     * Input starts at the selected slice's first byte. No seeking or source mutation.
     * The unknown-stream limit fails at the limit without reading an extra byte.
     * An explicit slice never reads a neighbor; a whole-stream claim confirms EOF.
     */
    fun full(uri: String, input: InputStream, extent: Extent, maxUnknownBytes: Long,
        checkCancelled: () -> Unit, progress: (Long, Long?) -> Unit): Result {
        require(maxUnknownBytes > 0L)
        val expected = when (extent) {
            is Extent.Slice -> extent.bytes
            is Extent.Whole -> extent.bytes
            Extent.Unknown -> null
        }
        require(expected == null || expected >= 0L)
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        checkCancelled()
        while (expected == null || total < expected) {
            checkCancelled()
            val remaining = (expected ?: maxUnknownBytes) - total
            check(remaining > 0L) { "Could not establish complete media identity within the unknown-length read limit." }
            val request = minOf(buffer.size.toLong(), remaining).toInt()
            val n = input.read(buffer, 0, request)
            checkCancelled()
            check(n in -1..request && n != 0) { "Media provider did not make valid read progress." }
            if (n < 0) {
                check(expected == null) { "Media ended before its declared length." }
                break
            }
            digest.update(buffer, 0, n)
            total += n.toLong()
            progress(total, expected)
        }
        if (extent is Extent.Whole) {
            checkCancelled()
            check(input.read() == -1) { "Media exceeded its reported whole-stream length." }
        }
        checkCancelled()
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        // Version and length-delimited URI make this deliberately disjoint from legacy keys.
        val key = "studio-media-v2:sha256-full|" + uri.length + ":" + uri + "|" + total + "|" + hex
        return Result(key, Kind.STRONG_FULL, total)
    }
}
