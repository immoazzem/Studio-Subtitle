package com.studiosubtitle

import java.lang.reflect.InvocationTargetException
import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

/** Host integration smoke for the actual built x86-64 JNI library only.
 * Reflection tests native rejection independently of the mandatory production verifier.
 * Never invoke the private method from application code.
 */
class StudioClassicBalancedHostJniTest {
    @Test fun nativeProducedSyntheticPacketRoundTrips() {
        val fixture=File(requireNotNull(System.getProperty("studio.qa.cta1")))
        val r=StudioClassicBalancedAlignment.parse(fixture.readBytes(),8)
        assertEquals(listOf(50364,10,11,50370),r.generation.ids)
        assertEquals(listOf(.5f,.9f),r.probabilities)
        assertEquals(listOf(0 to 0,0 to 1,1 to 1,2 to 2,2 to 3),r.path)
    }
    @Test fun actualJniRejectsMalformedPcmAndPreservesCancellationAndMissingModel() {
        assertTrue("Actual host shared library must load", StudioClassicCt2.available)
        for(method in listOf("nativeDecode","nativeDecodeAligned")) {
        val m=StudioClassicBalancedNative.javaClass.getDeclaredMethod(method,String::class.java,
            FloatArray::class.java, StudioClassicCt2.Control::class.java)
        m.isAccessible=true
        val nonexistent = File("missing-test-checkpoint").absoluteFile
        assertFalse(nonexistent.exists())
        fun failure(pcm: FloatArray, check: () -> Unit = {}): Throwable =
            assertThrows(InvocationTargetException::class.java) {
                m.invoke(StudioClassicBalancedNative, nonexistent.path, pcm, StudioClassicCt2.Control(check))
            }.cause!!
        assertTrue(failure(FloatArray(15)).message.orEmpty().contains("PCM"))
        assertTrue(failure(FloatArray(16){1.1f}).message.orEmpty().contains("PCM"))
        assertTrue(failure(FloatArray(16){Float.NaN}).message.orEmpty().contains("PCM"))
        val cancelled=CancellationException("stop test")
        assertSame(cancelled,failure(FloatArray(16)){throw cancelled})
        assertTrue(failure(FloatArray(16)).message.orEmpty().contains("model.bin"))
        // Repeating a cancelled or failed request must release the one-shot mutex.
        assertTrue(failure(FloatArray(16)).message.orEmpty().contains("model.bin"))
        }
    }
}
