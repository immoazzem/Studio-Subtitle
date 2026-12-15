package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RawJapaneseTest {
    @Test fun preservesRecognizerSegmentsAndTimingBeforeSentenceProcessing() {
        val b = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        fun record(start: Long, end: Long, text: String) {
            val bytes = text.toByteArray()
            b.putLong(start).putLong(end).putInt(bytes.size).put(bytes)
        }
        b.putInt(2)
        record(5, 20, " 猫。 "); b.putInt(0)
        record(25, 45, "犬！ "); b.putInt(0)
        val raw = mutableListOf<Cue>()
        nativeCues(b.array().copyOf(b.position()), 1000, 2000, raw)
        assertEquals(listOf(Cue(1050, 1200, " 猫。 "), Cue(1250, 1450, "犬！ ")), raw)
        assertTrue(Subtitle.srt(raw, preserveRecognizerSpacing = true).contains("\n 猫。 \n"))
        assertTrue(Subtitle.srt(raw).contains("\n猫。\n"))
    }
}
