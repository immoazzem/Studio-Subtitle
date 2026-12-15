package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioBackgroundProgressTest {
    @Test fun progressUsesOnlyTheActiveJobAndRealFiniteMeasurements() {
        val s = StudioState(running = true, backgroundWork = true, stage = "Detecting speech", progress = .563f)
        val notice = studioNoticeProgress(s, StudioBackgroundKind.MEDIA)
        assertTrue(notice.active)
        assertEquals("Detecting speech", notice.stage)
        assertEquals(56, notice.percent)
        assertNull(studioNoticeProgress(s.copy(progress = Float.NaN), StudioBackgroundKind.MEDIA).percent)
        assertNull(studioNoticeProgress(s.copy(progress = null), StudioBackgroundKind.MEDIA).percent)
        assertFalse(studioNoticeProgress(s, StudioBackgroundKind.DOWNLOAD).active)
    }

    @Test fun completionAndDownloadAreDistinctFromMediaOperation() {
        val s = StudioState(downloading = true, stage = "Verifying model", progress = null)
        assertTrue(studioNoticeProgress(s, StudioBackgroundKind.DOWNLOAD).active)
        assertFalse(studioNoticeProgress(s, StudioBackgroundKind.MEDIA).active)
        assertEquals("Models verified.", studioNoticeProgress(
            StudioState(info = "Models verified."), StudioBackgroundKind.DOWNLOAD).stage)
    }

    @Test fun stageMappingMatchesActualJobPhases() {
        assertEquals(0, studioProgressStep("Waiting for Wi-Fi · Model", true, false))
        assertEquals(1, studioProgressStep("Verifying FireRed speech detector", true, false))
        assertEquals(1, studioProgressStep("Extracting audio", false, true))
        assertEquals(0, studioProgressStep("Preparing audio", false, false))
        assertEquals(1, studioProgressStep("Loading Whisper Turbo · Pass 2 of 2", false, false))
        assertEquals(2, studioProgressStep("Saving subtitles", false, false))
    }
}
