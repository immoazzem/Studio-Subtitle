package com.studiosubtitle

import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StudioAuditokScenesTest {
    @Test fun officialAuditokAndWhisperJavTwoPassFixture() {
        val audio = ShortArray(1011200) { i ->
            if (i % 147200 < 128000) 200 else 0
        }
        var longest = 0
        val result = StudioAuditokScenes.detectPcm(audio.size.toLong(), { from, count ->
            longest = maxOf(longest, count)
            audio.copyOfRange(from.toInt(), from.toInt() + count)
        })
        // Exact boundaries from Auditok v0.5.2 audio.split + WhisperJAV v1.10.4 join_short_scenes.
        assertEquals(StudioAuditokScenes.Result(1, 7, 0,
            listOf(SampleSpan(0, 569600), SampleSpan(588800, 1011200))), result)
        assertTrue(longest in 800..102400)
    }

    @Test fun quietAudioDoesNotInventScenes() {
        val silence = StudioAuditokScenes.detectPcm(16000, { _, count -> ShortArray(count) })
        assertEquals(StudioAuditokScenes.Result(0, 0, 0, emptyList()), silence)
    }

    @Test fun finePassWithoutMatchesUsesUpstreamFixedLengthWithinChapter() {
        val result = StudioAuditokScenes.detect(50 * 16000, { _, _, pass ->
            if (pass.energy == 32) listOf(StudioAuditokScenes.Times(0.0, 50.0)) else emptyList()
        })
        assertEquals(StudioAuditokScenes.Result(1, 0, 2, listOf(SampleSpan(0, 800000))), result)
    }

    @Test fun equallyCloseShortPiecePrefersEarlierNeighbor() {
        val a = StudioAuditokScenes.Times(0.0, 12.0)
        val b = StudioAuditokScenes.Times(14.0, 15.0)
        val c = StudioAuditokScenes.Times(17.0, 30.0)
        assertEquals(listOf(StudioAuditokScenes.Times(0.0, 15.0), c),
            StudioAuditokScenes.joinShort(listOf(a, b, c), 12.0, 48.0))
    }

    @Test fun cancellationStopsBeforeAudioIsRead() {
        var reads = 0
        try {
            StudioAuditokScenes.detectPcm(16000, { _, count -> reads++; ShortArray(count) },
                checkCancelled = { throw CancellationException() })
            fail("Expected cancellation")
        } catch (_: CancellationException) { assertEquals(0, reads) }
    }
}
