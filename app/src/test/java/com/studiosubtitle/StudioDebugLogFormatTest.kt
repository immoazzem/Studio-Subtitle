package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Test

class StudioDebugLogFormatTest {
    @Test fun formatsMeasuredAndUnknownProgressSeparately() {
        assertEquals("not measured", debugPercent(null))
        assertEquals("not measured", debugPercent(Float.NaN))
        assertEquals("23%", debugPercent(.229f))
        assertEquals("30.0 s", debugElapsed(30_000))
        assertEquals("0.0 s", debugElapsed(-5))
    }
}
