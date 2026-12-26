package com.studiosubtitle

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** One streaming pass against a trusted model's exact byte count and SHA-256. */
internal object VerifiedModelCopy {
    enum class Problem { TRUNCATED, OVERRUN, DIGEST_MISMATCH }
    class VerificationFailure(val problem: Problem, message: String) : IOException(message)

    /**
     * Writes to [output] as bytes arrive. The caller owns both streams and MUST treat the
     * destination as staging: close/fsync it and publish only after this method returns
     * normally, and delete/discard staging after any error or cancellation.
     */
    fun copyVerified(
        input: InputStream,
        output: OutputStream,
        expectedBytes: Long,
        expectedSha256: String,
        checkCancelled: () -> Unit = {},
        progress: (bytesCopied: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ) {
        transfer(input, output, expectedBytes, shaBytes(expectedSha256), checkCancelled, progress)
    }

    /** Verify without writing; owns neither the stream nor any caller cancellation state. */
    fun verify(
        input: InputStream,
        expectedBytes: Long,
        expectedSha256: String,
        checkCancelled: () -> Unit = {},
        progress: (bytesCopied: Long, totalBytes: Long) -> Unit = { _, _ -> },
    ) {
        transfer(input, null, expectedBytes, shaBytes(expectedSha256), checkCancelled, progress)
    }

    data class Fingerprint(val bytes: Long, val sha256: String)

    /** Identify existing bytes without copying them or implying that they match a trusted pin. */
    fun fingerprint(input: InputStream, maximumBytes: Long, checkCancelled: () -> Unit): Fingerprint =
        transfer(input, null, maximumBytes, null, checkCancelled) { _, _ -> }

    /**
     * For providers that do not give a reliable size. Never copies more than [maximumBytes].
     * The fingerprint is NOT verification: match byte length and digest to the same trusted
     * pin before publishing the stage. An empty input yields a zero-byte fingerprint.
     */
    fun copyBounded(
        input: InputStream,
        output: OutputStream,
        maximumBytes: Long,
        checkCancelled: () -> Unit = {},
        progress: (bytesCopied: Long, maximumBytes: Long) -> Unit = { _, _ -> },
    ): Fingerprint = transfer(input, output, maximumBytes, null, checkCancelled, progress)

    private const val bufferBytes = 128 * 1024

    private fun transfer(
        input: InputStream,
        output: OutputStream?,
        maximumBytes: Long,
        expectedDigest: ByteArray?,
        checkCancelled: () -> Unit,
        progress: (Long, Long) -> Unit,
    ): Fingerprint {
        require(maximumBytes > 0) { "Model byte limit must be positive." }
        val digest = MessageDigest.getInstance("SHA-256")
        val chunk = ByteArray(bufferBytes)
        var copied = 0L

        checkCancelled()
        progress(0L, maximumBytes)
        while (copied < maximumBytes) {
            checkCancelled()
            val allowed = minOf(maximumBytes - copied, chunk.size.toLong()).toInt()
            var read = input.read(chunk, 0, allowed)
            if (read == 0) {
                // Broken or unusual providers can fail to advance on a bulk read.
                // A one-byte read avoids an unbounded retry loop.
                checkCancelled()
                val one = input.read()
                if (one < 0) read = -1 else {
                    chunk[0] = one.toByte()
                    read = 1
                }
            }
            checkCancelled()
            if (read < 0) {
                if (expectedDigest != null) throw VerificationFailure(
                    Problem.TRUNCATED, "Model ended early ($copied of $maximumBytes bytes).",
                )
                break
            }
            if (read > allowed) throw overrun(maximumBytes)
            digest.update(chunk, 0, read)
            output?.write(chunk, 0, read)
            copied += read
            if (copied < maximumBytes) progress(copied, maximumBytes)
        }

        if (copied == maximumBytes) {
            // Never write any byte past the limit. One probe detects extra data.
            checkCancelled()
            val extra = input.read()
            checkCancelled()
            if (extra != -1) throw overrun(maximumBytes)
        }
        val actualDigest = digest.digest()
        if (expectedDigest != null && !MessageDigest.isEqual(expectedDigest, actualDigest)) {
            throw VerificationFailure(
                Problem.DIGEST_MISMATCH, "Model SHA-256 does not match the pinned file.",
            )
        }
        if (copied == maximumBytes) progress(copied, maximumBytes)
        checkCancelled()
        return Fingerprint(copied, asHex(actualDigest))
    }

    private fun overrun(maximumBytes: Long) = VerificationFailure(
        Problem.OVERRUN, "Model is larger than the allowed size ($maximumBytes bytes).",
    )

    private fun asHex(bytes: ByteArray) = buildString(bytes.size * 2) {
        val digits = "0123456789abcdef"
        for (byte in bytes) {
            val value = byte.toInt() and 255
            append(digits[value ushr 4])
            append(digits[value and 15])
        }
    }

    private fun shaBytes(value: String): ByteArray {
        val hex = value.trim()
        fun nibble(c: Char): Int = when (c) {
            in '0'..'9' -> c - '0'
            in 'a'..'f' -> c - 'a' + 10
            in 'A'..'F' -> c - 'A' + 10
            else -> -1
        }
        require(hex.length == 64 && hex.all { nibble(it) >= 0 }) { "Pinned model SHA-256 is not valid." }
        return ByteArray(32) { i -> ((nibble(hex[2 * i]) shl 4) or nibble(hex[2 * i + 1])).toByte() }
    }
}
