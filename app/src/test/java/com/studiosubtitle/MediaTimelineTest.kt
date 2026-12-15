package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaTimelineTest {
    @Test fun continuous48kStereoEquivalentRemainsOneSecond() {
        var written = 0
        val sink = TimelinePcm({ sample ->
            assertTrue(sample in 8189..8195)
            written++
        }, {})
        repeat(100) { sink.push(FloatArray(480) { 0.25f }, 48_000, it * 10_000L) }
        sink.finish()
        assertEquals(16_000, written)
    }

    @Test fun insertsSilenceForTimelineGaps() {
        val output = mutableListOf<Short>()
        val sink = TimelinePcm({ output.add(it) }, {})
        sink.push(FloatArray(160) { 0.25f }, 16_000, 10_000L)
        sink.push(FloatArray(160) { -0.25f }, 16_000, 50_000L)
        sink.finish()
        assertEquals(960, output.size)
        assertTrue(output.subList(0, 160).all { it == 0.toShort() })
        assertTrue(output.subList(160, 320).all { it == 8192.toShort() })
        assertTrue(output.subList(320, 800).all { it == 0.toShort() })
        assertTrue(output.subList(800, 960).all { it == (-8192).toShort() })
    }

}

