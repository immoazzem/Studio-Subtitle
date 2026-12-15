package com.studiosubtitle

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class VerifiedModelCopyTest {
    private fun digest(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
    private val data = ByteArray(350_000) { (it % 251).toByte() }

    @Test fun exactCopyAndHashStreamsInChunksAndLeavesStreamsOpen() {
        val source = object : ByteArrayInputStream(data) {
            override fun close() = error("source unexpectedly closed")
        }
        val output = object : ByteArrayOutputStream() {
            override fun close() = error("destination unexpectedly closed")
        }
        val observed = mutableListOf<Long>()
        VerifiedModelCopy.copyVerified(source, output, data.size.toLong(), " ${digest(data).uppercase()} ",
            progress = { a, b ->
                assertEquals(data.size.toLong(), b)
                observed.add(a)
            })
        assertArrayEquals(data, output.toByteArray())
        assertEquals(0L, observed.first())
        assertEquals(data.size.toLong(), observed.last())
        assertTrue(observed.size > 2)
        assertTrue(observed.zipWithNext().all { (a,b) -> b > a })
        VerifiedModelCopy.verify(ByteArrayInputStream(data), data.size.toLong(), digest(data))
    }

    @Test fun truncatedOverrunAndCorruptHaveDifferentErrorsAndNeverReachVerified100Percent() {
        val corrupt = data.copyOf().apply { this[500] = (this[500] + 1).toByte() }
        val cases = listOf(
            data.copyOf(data.size - 1) to VerifiedModelCopy.Problem.TRUNCATED,
            (data + 127.toByte()) to VerifiedModelCopy.Problem.OVERRUN,
            corrupt to VerifiedModelCopy.Problem.DIGEST_MISMATCH,
        )
        for ((bytes, expected) in cases) {
            val output = ByteArrayOutputStream()
            val result = assertThrows(VerifiedModelCopy.VerificationFailure::class.java) {
                VerifiedModelCopy.copyVerified(ByteArrayInputStream(bytes), output, data.size.toLong(), digest(data),
                    progress = { actual, total -> assertTrue(actual < total) })
            }
            assertEquals(expected, result.problem)
            assertTrue(output.size() <= data.size)
        }
    }

    @Test fun unknownSizeFingerprintDoesNotPublishOrCopyBeyondCap() {
        val validTarget = ByteArrayOutputStream()
        val received = VerifiedModelCopy.copyBounded(ByteArrayInputStream(data), validTarget, 400_000)
        assertEquals(VerifiedModelCopy.Fingerprint(data.size.toLong(), digest(data)), received)
        assertArrayEquals(data, validTarget.toByteArray())
        val target = ByteArrayOutputStream()
        val result = assertThrows(VerifiedModelCopy.VerificationFailure::class.java) {
            VerifiedModelCopy.copyBounded(ByteArrayInputStream(data), target, 10)
        }
        assertEquals(VerifiedModelCopy.Problem.OVERRUN, result.problem)
        assertArrayEquals(data.copyOf(10), target.toByteArray())
        assertEquals(VerifiedModelCopy.Fingerprint(0, digest(byteArrayOf())),
            VerifiedModelCopy.copyBounded(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream(), 1))
    }

    @Test fun invalidPinnedDigestAndSizeAreRejectedBeforeReading() {
        val unreadable = object : InputStream() {
            override fun read(): Int = error("invalid pin read the stream")
        }
        for (pin in listOf("0", "g".repeat(64), "é".repeat(64))) {
            assertThrows(IllegalArgumentException::class.java) {
                VerifiedModelCopy.verify(unreadable, 12, pin)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            VerifiedModelCopy.verify(unreadable, 0, digest(data))
        }
    }

    @Test fun cancelBetweenReadAndWriteOrDuringProgressWithoutClosingCallerStreams() {
        var cancelled = false
        val source = object : ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                super.read(b, off, len).also { cancelled = true }
        }
        val target = ByteArrayOutputStream()
        assertThrows(CancellationException::class.java) {
            VerifiedModelCopy.copyVerified(source, target, data.size.toLong(), digest(data),
                checkCancelled = { if (cancelled) throw CancellationException() })
        }
        assertEquals(0, target.size())
        cancelled = false
        assertThrows(CancellationException::class.java) {
            VerifiedModelCopy.copyVerified(ByteArrayInputStream(data), target, data.size.toLong(), digest(data),
                checkCancelled = { if (cancelled) throw CancellationException() },
                progress = { a, _ -> if (a > 0) cancelled = true })
        }
        assertTrue(target.size() in 1 until data.size)
    }

    @Test fun providerReadReturningZeroAdvancesAndWriteFailureIsNotSwallowed() {
        val source = object : ByteArrayInputStream(data) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        val small = byteArrayOf(1, 2, 3)
        val smallSource = object : ByteArrayInputStream(small) {
            override fun read(b: ByteArray, off: Int, len: Int): Int = 0
        }
        val target = ByteArrayOutputStream()
        VerifiedModelCopy.copyVerified(smallSource, target, 3, digest(small))
        assertArrayEquals(small, target.toByteArray())
        val failure = IOException("disk full")
        val broken = object : ByteArrayOutputStream() {
            override fun write(b: ByteArray, off: Int, len: Int) { throw failure }
        }
        assertSame(failure, assertThrows(IOException::class.java) {
            VerifiedModelCopy.copyVerified(source, broken, data.size.toLong(), digest(data))
        })
    }
}
