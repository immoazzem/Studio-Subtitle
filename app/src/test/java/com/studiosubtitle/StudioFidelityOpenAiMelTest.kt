package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityOpenAiMelTest {
    @Test fun croppedContentIsNotTheNormalizedRightPad() {
        val frames = 3003
        val values = FloatArray(80 * frames) { -(it % frames + 1).toFloat() }
        val p = StudioFidelityOpenAiMel.Padded(639, values)
        val w = p.window(1)!!
        assertEquals(2, w.framesRead)
        for (band in 0 until 80) {
            val at = band * 3000
            assertEquals(-2f, w.values[at], 0f)
            assertEquals(-3f, w.values[at + 1], 0f)
            assertEquals(0, w.values[at + 2].toRawBits())
            assertEquals(0, w.values[at + 2999].toRawBits())
        }
        assertEquals(1, p.window(1, 2)!!.framesRead)
        assertNull(p.window(3))
        assertNull(p.window(Int.MAX_VALUE))
    }
    @Test fun noSubhopDecodeAndFailClosedOnInvalidBoundaries() {
        val tiny = StudioFidelityOpenAiMel.Padded(159, FloatArray(80 * 3000))
        assertNull(tiny.window(0))
        assertThrows(IllegalArgumentException::class.java) { tiny.window(-1) }
        assertThrows(IllegalArgumentException::class.java) { tiny.window(0, 1) }
        assertThrows(IllegalArgumentException::class.java) { StudioFidelityOpenAiMel.Padded(160, FloatArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { StudioFidelityOpenAiMel.fromPcm(floatArrayOf()) }
        assertThrows(InterruptedException::class.java) { tiny.window(0) { throw InterruptedException() } }
    }
}
