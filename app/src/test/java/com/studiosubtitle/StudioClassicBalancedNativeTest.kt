package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class StudioClassicBalancedNativeTest {
    @Test fun missingOrCorruptBundleNeverCallsNative() {
        val dir = Files.createTempDirectory("balanced-guard").toFile()
        try {
            var calls = 0
            val invoke = { _: String, _: FloatArray, _: () -> Unit -> calls++; ByteArray(0) }
            assertThrows(IllegalArgumentException::class.java) {
                StudioClassicBalancedNative.decodeVerifiedWith(dir, FloatArray(16), {}, invoke)
            }
            assertEquals(0, calls)
            StudioClassicBalancedModel.assets.forEach { File(dir, it.name).writeBytes(byteArrayOf(1)) }
            assertThrows(IllegalArgumentException::class.java) {
                StudioClassicBalancedNative.decodeVerifiedWith(dir, FloatArray(16), {}, invoke)
            }
            assertEquals(0, calls)
        } finally { dir.deleteRecursively() }
    }

    @Test fun invalidSamplesRejectedBeforeBundleOrDispatch() {
        val invalid = listOf(FloatArray(15), FloatArray(480001), FloatArray(16) { Float.NaN }, FloatArray(16){1.01f})
        for (pcm in invalid) {
            var calls = 0
            val error = assertThrows(IllegalArgumentException::class.java) {
                StudioClassicBalancedNative.decodeVerifiedWith(File("missing-checkpoint"), pcm, {}) { _,_,_ -> calls++; ByteArray(0) }
            }
            assertTrue(error.message.orEmpty().contains("PCM"))
            assertEquals(0, calls)
        }
    }

    @Test fun cancellationPrecedesBundleOrDispatch() {
        var calls=0
        assertThrows(CancellationException::class.java) {
            StudioClassicBalancedNative.decodeVerifiedWith(File("missing-checkpoint"),FloatArray(16),{throw CancellationException()}){_,_,_->calls++;ByteArray(0)}
        }
        assertEquals(0,calls)
    }
}
