package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class StudioSileroV6SpansTest {
    private fun collect(p: FloatArray, opts: StudioSileroV6Spans.Options): List<StudioSileroV6Spans.Span> {
        val out = mutableListOf<StudioSileroV6Spans.Span>()
        val split = StudioSileroV6Spans((p.size-1)*512L, opts, emit=out::add)
        p.forEach { split.accept(floatArrayOf(it)) }
        split.finish()
        return out
    }

    @Test fun sharesPaddingAndRetainsUnterminatedTail() {
        val data = floatArrayOf(0f, .8f,.8f,0f,0f,.8f,.8f,.8f)
        assertEquals(listOf(StudioSileroV6Spans.Span(0,2048),StudioSileroV6Spans.Span(2048,3584)),
            collect(data,StudioSileroV6Spans.Options(minSilenceMs=32,padMs=64)))
    }

    @Test fun hysteresisUsesStrictNegativeThresholdAndSpeechLength() {
        val data=floatArrayOf(.5f,.4f,.4f,.3f,0f)
        assertEquals(listOf(StudioSileroV6Spans.Span(0,1536)),
            collect(data,StudioSileroV6Spans.Options(negThreshold=.4,minSilenceMs=32,padMs=0)))
        assertTrue(collect(data,StudioSileroV6Spans.Options(negThreshold=.4,minSilenceMs=32,padMs=0,minSpeechMs=96)).isEmpty())
    }

    @Test fun cancellationAndProbabilityCountAreChecked() {
        val split=StudioSileroV6Spans(512,emit={})
        split.accept(floatArrayOf(.8f))
        assertThrows(IllegalStateException::class.java) { split.finish() }
        split.accept(floatArrayOf(.8f))
        split.finish()
        assertThrows(IllegalStateException::class.java) { split.accept(floatArrayOf(0f)) }
        val stopped=StudioSileroV6Spans(512,checkCancelled={throw CancellationException()},emit={})
        assertThrows(CancellationException::class.java) { stopped.accept(floatArrayOf(.2f)) }
    }
}
