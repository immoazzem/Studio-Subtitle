package com.studiosubtitle

import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedJobTest {
    private fun source(at: Long, n: Int): FloatArray = FloatArray(n)
    private fun scan(n: Long, probability: Float) = { consume: (Long, FloatArray) -> Unit ->
        consume(0L, FloatArray((n / 512 + 1).toInt()) { probability })
    }
    private fun terminal(frames: Int): StudioClassicBalancedWords.CommittedResult {
        val ids = listOf(50364, 11, 50364 + frames / 2)
        val plan = StudioClassicCommittedAlignment.plan(ids, frames)
        val path = mutableListOf(0 to 0)
        var column = 0
        while (column < minOf(40, frames / 2 - 1)) path += 0 to ++column
        path += 1 to column
        while (column < frames / 2 - 1) path += 1 to ++column
        val raw = StudioClassicCommittedAlignment.Result(
            StudioClassicLongTrial.Packet(ids, -.1f, .2f, false, false),
            frames, plan, listOf(.8f), path)
        return StudioClassicBalancedWords.CommittedResult(
            raw, StudioClassicBalancedWords.mapCommitted(raw) { "日".toByteArray() })
    }
    private fun noModel(): File = error("Model preparation must not start")
    private fun noDecode(
        directory: File, original: Long, speech: List<StudioClassicSpeechMap.Span>,
        read: (Long, Int) -> FloatArray, cancel: () -> Unit, progress: (Long, Long) -> Unit
    ): StudioClassicBalancedMultiTrial.Result = error("Decode must not start")

    @Test fun durationAndResourceGuardsPrecedeAnyVadOrModelWork() {
        for (n in listOf(0L, 1_920_001L)) {
            assertThrows(IllegalArgumentException::class.java) {
                StudioClassicBalancedJob.run(n, ::source, { error("VAD must not run") }, ::noModel,
                    ::noDecode, checkResources = {})
            }
        }
        assertEquals("MEMORY", assertThrows(IllegalStateException::class.java) {
            StudioClassicBalancedJob.run(144000, ::source, { error("VAD must not run") }, ::noModel,
                ::noDecode, checkResources = { error("MEMORY") })
        }.message)
    }

    @Test fun memoryFloorRefusesLowMemoryAndSmallAvailableHeadroom() {
        val four = 4L * 1024 * 1024 * 1024
        assertThrows(IllegalStateException::class.java) { StudioClassicBalancedJob.requireMemory(four - 1, 0, false) }
        assertThrows(IllegalStateException::class.java) { StudioClassicBalancedJob.requireMemory(four, 0, true) }
        assertThrows(IllegalStateException::class.java) { StudioClassicBalancedJob.requireMemory(four, four + 1, false) }
        StudioClassicBalancedJob.requireMemory(four, 0, false)
    }

    @Test fun absentSpeechDoesNotDownloadTheLargeModel() {
        val silent = StudioClassicBalancedJob.run(144000, ::source, scan(144000, 0f), ::noModel, ::noDecode)
        assertEquals(StudioClassicBalancedMultiTrial.Status.NO_MAPPED_SPEECH, silent.status)
        assertTrue(silent.cues.isEmpty())
    }

    @Test fun finalFractionalFrameUsesEveryRealSampleAndPreservesTimeline() {
        // All-speech VAD ends at the real source extent, not a 160-sample boundary.
        for (n in listOf(144001L, 144159L)) {
            val reads = mutableListOf<Pair<Long, Int>>()
            val input = FloatArray(n.toInt()) { (it % 101 - 50) / 50f }
            val r = StudioClassicBalancedJob.run(n,
                { at, count -> reads += at to count; input.copyOfRange(at.toInt(), at.toInt()+count) },
                scan(n, 1f), { File("test") },
                { _, original, spans, read, cancel, progress ->
                    assertEquals(listOf(StudioClassicSpeechMap.Span(0, n)), spans)
                    StudioClassicBalancedMultiTrial.run(original, spans, read, { pcm ->
                        assertArrayEquals(input, pcm, 0f)
                        terminal(pcm.size / 160)
                    }, cancel, progress)
                })
            assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE, r.status)
            assertEquals(listOf(0L to n.toInt()), reads)
            assertEquals(n / 160, r.consumedFrames)
            assertEquals("日", r.cues.single().text)
            assertTrue(r.cues.single().endMs <= n / 16)
        }
    }

    @Test fun fractionalTailWithCompactedGapReadsOnlyOriginalSpans() {
        val sourceSamples = 160001L
        val spans = listOf(StudioClassicSpeechMap.Span(16000, 48003),
            StudioClassicSpeechMap.Span(64003, 160001))
        val reads = mutableListOf<Pair<Long, Int>>()
        val r = StudioClassicBalancedMultiTrial.run(sourceSamples, spans,
            { at, n -> reads += at to n; FloatArray(n) { ((at + it) % 101 - 50) / 50f } },
            { pcm ->
                assertEquals(128001, pcm.size)
                assertEquals(((48002L % 101 - 50) / 50f), pcm[32002], 0f)
                assertEquals(((64003L % 101 - 50) / 50f), pcm[32003], 0f)
                assertEquals(((160000L % 101 - 50) / 50f), pcm.last(), 0f)
                terminal(pcm.size / 160)
            })
        assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE, r.status)
        assertEquals(listOf(16000L to 32003, 64003L to 95998), reads)
        assertEquals(800L, r.consumedFrames)
        assertTrue(r.cues.single().startMs >= 1000)
        assertTrue(r.cues.single().endMs <= sourceSamples / 16)
    }

    @Test fun terminalFullWindowCannotSilentlyDiscardFractionalTail() {
        val r = StudioClassicBalancedMultiTrial.run(480001, listOf(StudioClassicSpeechMap.Span(0,480001)),
            ::source, { terminal(it.size / 160) })
        assertEquals(StudioClassicBalancedMultiTrial.Status.INCOMPLETE, r.status)
        assertTrue(r.cues.isEmpty())
        assertEquals("", r.srt)
    }

    @Test fun genuinelySubstrideStillNeverClaimsCompletion() {
        for (n in listOf(159L, 160L, 319L)) {
            val r = StudioClassicBalancedMultiTrial.run(n, listOf(StudioClassicSpeechMap.Span(0,n)),
                ::source, { error("No reliable alignment for fewer than two frames") })
            assertEquals(StudioClassicBalancedMultiTrial.Status.INCOMPLETE, r.status)
            assertTrue(r.cues.isEmpty())
        }
    }

    @Test fun outOfOrderVadRowsFailBeforeDownload() {
        assertThrows(IllegalStateException::class.java) {
            StudioClassicBalancedJob.run(144000, ::source, { consume -> consume(1L, floatArrayOf(1f)) },
                ::noModel, ::noDecode)
        }
    }

    @Test fun completePathRunsRealBoundedTimingOrchestrator() {
        val stages = mutableListOf<String>()
        val result = StudioClassicBalancedJob.run(144000, ::source, scan(144000, 1f), { File("test") },
            { _, original, spans, read, cancel, progress ->
                assertEquals(listOf(StudioClassicSpeechMap.Span(0, 144000)), spans)
                StudioClassicBalancedMultiTrial.run(original, spans, read,
                    { pcm -> terminal(pcm.size / 160) }, cancel, progress)
            }, onStage = { title, _ -> stages += title })
        assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE, result.status)
        assertEquals(900L, result.consumedFrames)
        assertEquals("日", result.cues.single().text)
        assertTrue(result.cues.single().endMs <= 9000)
        assertTrue(stages.any { it.startsWith("Transcribing Japanese") })
    }

    @Test fun cannotAcceptDecoderCompleteClaimWithMissingFramesOrInvalidCue() {
        for ((cues, frames) in listOf(listOf(Cue(0,100,"日")) to 899L,
            listOf(Cue(0,9001,"日")) to 900L)) {
            assertThrows(IllegalStateException::class.java) {
                StudioClassicBalancedJob.run(144000, ::source, scan(144000, 1f), { File("test") },
                    { _, _, _, _, _, _ -> StudioClassicBalancedMultiTrial.Result(
                        StudioClassicBalancedMultiTrial.Status.COMPLETE, null, cues, Subtitle.srt(cues,true), 1, 1, frames) })
            }
        }
    }

    @Test fun cancellationAfterModelPreparationPreventsDecode() {
        var cancelled = false
        assertThrows(CancellationException::class.java) {
            StudioClassicBalancedJob.run(144000, ::source, scan(144000, 1f),
                { cancelled = true; File("test") }, ::noDecode,
                checkCancelled = { if (cancelled) throw CancellationException("STOP") })
        }
    }
}
