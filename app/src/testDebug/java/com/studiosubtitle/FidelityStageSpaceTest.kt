package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Real streamed staging with a deterministic free-space probe. No model download and no
 * filling the CI/phone filesystem. An accepted callback stands in for loading verified bytes. */
class FidelityStageSpaceTest {
    private val reserve = 64L shl 20
    private fun withSource(size: Int, block: (File, String) -> Unit) {
        val root = Files.createTempDirectory("fidelity-stage-space").toFile()
        val original = File(root, "graph.fixture")
        val prior = File(root, "previous-diagnostic.json")
        val bytes = ByteArray(size) { (it % 103).toByte() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") {
            "%02x".format(it.toInt() and 255)
        }
        try {
            original.writeBytes(bytes); prior.writeText("unchanged")
            block(original, digest)
            assertEquals("unchanged", prior.readText())
            assertArrayEquals(bytes, original.readBytes())
            assertTrue(File(root, ".fidelity-verified-stage").listFiles().orEmpty().isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun cannotStartAStageWhenUnmeasurableOrOneByteShort() = withSource(65537) { src, digest ->
        for (space in listOf(-1L, 0L, reserve + src.length() - 1)) {
            var loaded = false
            val err = assertThrows(IllegalStateException::class.java) {
                StudioFidelityTinyDecoder.withVerifiedFile(src,digest,src.length().toInt(),{}, { space }) {
                    loaded = true
                }
            }
            assertTrue(err.message.orEmpty().contains("storage", ignoreCase=true))
            assertFalse(loaded)
            assertTrue(File(src.parent, ".fidelity-verified-stage").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun concurrentSpaceLossDuringCopyAbortsAndRemovesPartial() = withSource(9 * 1024 * 1024 + 1) { src, digest ->
        var measuredNonemptyPartial = false; var loaded = false
        assertThrows(IllegalStateException::class.java) {
            StudioFidelityTinyDecoder.withVerifiedFile(src,digest,src.length().toInt(),{}, { stageDir ->
                val copied = stageDir.listFiles().orEmpty().singleOrNull()?.length() ?: 0
                if (copied in 1 until src.length()) {
                    measuredNonemptyPartial = true
                    reserve - 1
                } else Long.MAX_VALUE
            }) { loaded = true }
        }
        assertTrue("No mid-stream check on the nonempty partial", measuredNonemptyPartial)
        assertFalse(loaded)
    }

    @Test fun reserveIsCheckedAfterCopyBeforeHandingFileToLoader() = withSource(173) { src, digest ->
        var loaded = false
        assertThrows(IllegalStateException::class.java) {
            StudioFidelityTinyDecoder.withVerifiedFile(src,digest,src.length().toInt(),{}, { stageDir ->
                if (stageDir.listFiles().orEmpty().singleOrNull()?.length() == src.length()) reserve - 1
                else Long.MAX_VALUE
            }) { loaded = true }
        }
        assertFalse(loaded)
    }

    @Test fun exactBoundaryIsAllowedWithoutChangingSourceOrPriorResult() = withSource(190000) { src, digest ->
        val remainingQueries = mutableListOf<Long>()
        var loaded = 0
        StudioFidelityTinyDecoder.withVerifiedFile(src,digest,src.length().toInt(),{}, { stageDir ->
            val left = src.length() - (stageDir.listFiles().orEmpty().singleOrNull()?.length() ?: 0L)
            remainingQueries += left; reserve + left
        }) { staged ->
            loaded += 1
            assertNotEquals(src.canonicalPath, staged.canonicalPath)
            assertArrayEquals(src.readBytes(), staged.readBytes())
        }
        assertEquals(1, loaded)
        assertEquals(src.length(), remainingQueries.firstOrNull())
        assertEquals(0L, remainingQueries.lastOrNull())
    }
}
