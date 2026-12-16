package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioAudioExportNameTest {
    @Test fun keepsOpenedFileStemAndOnlyChangesMediaSuffix() {
        assertEquals("Film.01.日本語.wav", studioAudioExportName("Film.01.日本語.MP4"))
        assertEquals("Episode.01.wav", studioAudioExportName("Episode.01"))
        assertEquals("Recorded.wav", studioAudioExportName("Recorded.wav"))
    }
    @Test fun choosesUsableNameWithoutPathOrZeroLength() {
        assertEquals("a_b_c.wav", studioAudioExportName("a/b:c.mkv"))
        assertEquals("studio-audio.wav", studioAudioExportName(null))
        assertEquals("studio-audio.wav", studioAudioExportName(".mp4"))
        val long = studioAudioExportName("日本語".repeat(100) + ".mkv")
        assertTrue(long.toByteArray(Charsets.UTF_8).size <= 234)
        assertTrue(long.endsWith(".wav"))
    }
}
