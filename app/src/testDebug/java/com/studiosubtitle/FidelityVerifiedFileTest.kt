package com.studiosubtitle
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class FidelityVerifiedFileTest {
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    @Test fun verifiedBytesAreIsolatedAndRemovedEvenWhenSourceChanges() {
        val dir=Files.createTempDirectory("fidelity-stage-test").toFile()
        try {
            val src=File(dir,"encoder.fixture")
            val original=ByteArray(140_000){(it % 211).toByte()};src.writeBytes(original)
            var staged:File?=null
            StudioFidelityTinyDecoder.withVerifiedFile(src,hash(original),original.size,{}){ file ->
                staged=file;assertNotEquals(src.canonicalPath,file.canonicalPath)
                src.writeText("different");assertArrayEquals(original,file.readBytes())
            }
            assertFalse(checkNotNull(staged).exists())
        } finally { dir.deleteRecursively() }
    }
    @Test fun rejectedOrCancelledCopiesNeverReachLoaderAndLeaveNoPartial() {
        val dir=Files.createTempDirectory("fidelity-interrupted").toFile()
        try {
            val src=File(dir,"fixture");val bytes=ByteArray(180_000){13};src.writeBytes(bytes)
            var calls=0
            assertThrows(IllegalArgumentException::class.java) {
                StudioFidelityTinyDecoder.withVerifiedFile(src,"0".repeat(64),bytes.size,{}) { calls++ }
            }
            var checks=0
            assertThrows(CancellationException::class.java) {
                StudioFidelityTinyDecoder.withVerifiedFile(src,hash(bytes),bytes.size,{if(++checks==3)throw CancellationException()}) { calls++ }
            }
            assertEquals(0,calls);assertTrue(File(dir,".fidelity-verified-stage").listFiles().orEmpty().isEmpty())
        } finally { dir.deleteRecursively() }
    }
}
