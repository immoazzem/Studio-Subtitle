package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicCt2Test {
    private fun result(flags: Int, start: Int, end: Int, text: ByteArray): ByteArray =
        ByteBuffer.allocate(20 + text.size).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(flags).putInt(1).putInt(start).putInt(end).putInt(text.size).put(text).array()

    @Test fun preservesMeasuredCueAndIncompleteState() {
        val parsed = StudioClassicCt2.parsePreview(result(1, 0, 5520, "日本語".toByteArray()), 8960)
        assertEquals(listOf(Cue(0, 5520, "日本語")), parsed.cues)
        assertTrue(parsed.incomplete)
    }

    @Test fun rejectsOutOfRangeInventedAndMalformedTimestampsOrBytes() {
        for (wire in listOf(
            result(0, 0, 9000, "日本語".toByteArray()),
            result(1, 0, 1, "日本語".toByteArray()),
            result(1, 0, 20, byteArrayOf(0xc0.toByte(), 0x80.toByte())),
            result(2, 0, 20, "日本語".toByteArray()),
            result(0, 0, 20, "日本語".toByteArray()) + 5.toByte(),
        )) assertThrows(IllegalStateException::class.java) { StudioClassicCt2.parsePreview(wire, 8960) }
    }

    @Test fun refusesMissingBundleAndCancelsBeforeVerification() {
        val dir = Files.createTempDirectory("classic-ct2").toFile()
        try {
            assertThrows(IllegalArgumentException::class.java) { StudioClassicCt2Model.verify(dir) }
            assertThrows(CancellationException::class.java) {
                StudioClassicCt2Model.verify(dir) { throw CancellationException() }
            }
        } finally { dir.deleteRecursively() }
    }
}
