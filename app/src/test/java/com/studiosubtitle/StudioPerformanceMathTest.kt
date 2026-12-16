package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioPerformanceMathTest {
    @Test fun sampledCpuAndCoreEquivalents() {
        assertEquals(250.0, studioCpuPercent(2500, 1000)!!, 0.001)
        assertEquals(2.5, studioCoreEquivalent(250.0)!!, 0.001)
        assertEquals(.3125f, studioCpuCapacityFraction(250.0, 8)!!, .0001f)
    }

    @Test fun idleIsRealButInvalidSamplesStayUnmeasured() {
        assertEquals(0f, studioCpuCapacityFraction(0.0, 8)!!, .0001f)
        assertNull(studioCpuPercent(-1, 1000))
        assertNull(studioCpuPercent(10, 0))
        assertNull(studioCoreEquivalent(Double.NaN))
        assertNull(studioCpuCapacityFraction(null, 8))
        assertNull(studioCpuCapacityFraction(20.0, 0))
        assertNull(studioCpuCapacityFraction(20.0, null))
    }

    @Test fun capacityClampsAfterAvailableProcessorsChange() {
        assertEquals(1f, studioCpuCapacityFraction(820.0, 8)!!, .0001f)
        assertEquals(8.2, studioCoreEquivalent(820.0)!!, .0001)
    }
}
