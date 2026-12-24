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

    @Test fun absentSpeechAndInexactFrameExtentDoNotDownloadTheLargeModel() {
        val silent = StudioClassicBalancedJob.run(144000, ::source, scan(144000, 0f), ::noModel, ::noDecode)
        assertEquals(StudioClassicBalancedMultiTrial.Status.NO_MAPPED_SPEECH, silent.status)
        assertTrue(silent.cues.isEmpty())
        val unaligned = StudioClassicBalancedJob.run(144001, ::source, scan(144001, 1f), ::noModel, ::noDecode)
        assertEquals(StudioClassicBalancedMultiTrial.Reason.UNALIGNED_EXTENT, unaligned.reason)
        assertEquals("", unaligned.srt)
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
