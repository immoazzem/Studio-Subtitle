package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityTinyPolicyTest {
    private val p=StudioFidelityTinyPolicy
    private fun scores()=FloatArray(p.vocab){-30f}
    @Test fun zeroSecondsHasNoInitialIndexCapInPinnedWhisper() {
        val a=scores();a[35]=120f;a[p.firstTimestamp+50]=5f;a[p.firstTimestamp]=4f
        val f=p.filtered(a,intArrayOf())
        assertFalse(f[35].isFinite());assertFalse(f[p.eot].isFinite())
        assertArrayEquals(intArrayOf(p.firstTimestamp+50,p.firstTimestamp),p.top2(f))
        assertEquals(120f,a[35],0f)
    }
    @Test fun consecutiveTimestampsRequireTextAndMonotonicity() {
        val a=scores();a[37]=12f;a[38]=11f;a[p.firstTimestamp+4]=50f
        val f=p.filtered(a,intArrayOf(p.firstTimestamp,37,p.firstTimestamp+4,p.firstTimestamp+4))
        assertArrayEquals(intArrayOf(37,38),p.top2(f))
        assertFalse(f[p.firstTimestamp+4].isFinite());assertFalse(f[p.noTimestamps].isFinite())
        // A closing timestamp permits EOT or the same timestamp again, but not earlier ones or text.
        val b=scores();b[p.eot]=29f
        val g=p.filtered(b,intArrayOf(p.firstTimestamp,37,p.firstTimestamp+4))
        assertTrue(g[p.eot].isFinite());assertFalse(g[37].isFinite())
        assertFalse(g[p.firstTimestamp+3].isFinite());assertTrue(g[p.firstTimestamp+4].isFinite())
    }
    @Test fun summedTimestampMassCanWinEvenWhenEachIsLower() {
        val a=scores();a[37]=5f
        for(i in p.firstTimestamp+1 until p.vocab) a[i]=0f
        val f=p.filtered(a,intArrayOf(p.firstTimestamp,37))
        assertFalse(f[37].isFinite());assertFalse(f[p.firstTimestamp].isFinite())
        assertTrue(f[p.firstTimestamp+1].isFinite())
        val b=a.copyOf();b[37]=10f
        assertTrue(p.filtered(b,intArrayOf(p.firstTimestamp,37))[37].isFinite())
    }
    @Test fun validatePrefixAndInputs() {
        assertArrayEquals(intArrayOf(p.sot,50266,50359),p.initial(intArrayOf()))
        assertArrayEquals(intArrayOf(p.previous,42,p.sot,50266,50359),p.initial(intArrayOf(42)))
        assertTrue(runCatching { p.initial(intArrayOf(p.noSpeech)) }.isFailure)
        assertTrue(runCatching { p.filtered(FloatArray(p.vocab){Float.NaN},intArrayOf()) }.isFailure)
        assertTrue(runCatching { p.noSpeechProbability(floatArrayOf(1f)) }.isFailure)
    }
}
