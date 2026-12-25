package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityGroupTimelineTest {
    private val f = StudioFidelityGroupTimeline
    @Test fun originalFractionalClockIsNotTheSliceStartAndWordsRemainGroupLocal() {
        val raw = listOf(StudioFidelityGroupTimeline.Raw(-0.01, 0.02, "　台詞　", -0.2))
        val pcm = FloatArray(320) { it.toFloat() }
        val span = f.bounds(pcm.size, 16000, listOf(0.001099 to 0.004, 0.005 to 0.01099))!!
        assertEquals(17, span.startSample); assertEquals(175, span.endSample)
        assertEquals(158, f.audio(pcm,span).size)
        assertEquals(80f, f.audio(pcm,span)[63], 0f)
        val got = f.process(raw, span.offset, StudioFidelityGroupTimeline.Gate())
        assertEquals(raw[0].start + 0.001099, got.rows.single().start, 0.0)
        assertEquals("台詞",got.rows.single().text); assertEquals("　台詞　",raw.single().text)
        assertNull(f.bounds(pcm.size,16000,emptyList()))
    }
    @Test fun masterGateDoesNotDisableTextRulesAndShortMarginIsSubtracted() {
        fun row(t:String,p:Double) = StudioFidelityGroupTimeline.Raw(0.0,1.0,t,p)
        val data=listOf(row("　",0.0),row("スポンサーです",0.0),row("Thank you Thank you 視聴",-0.9),row("[MUSIC]",-.2),row("語",-1.2))
        val off=f.process(data,0.0,StudioFidelityGroupTimeline.Gate(false,-1.0,0.0,true,1.0))
        assertEquals(3,off.rows.size);assertEquals(-1.2,off.rows.first().avg,1e-14)
        val on=f.process(data,0.0,StudioFidelityGroupTimeline.Gate(true,-1.0,.25,true,1.0))
        assertEquals(2,on.rows.size);assertEquals(0,on.logprob);assertEquals(1,on.nonverbal)
    }
    @Test fun quantizeBeforeAddingSceneOffsetAndRepairCollapsedSpan() {
        val p=f.process(listOf(StudioFidelityGroupTimeline.Raw(.00174,.00179,"X"),StudioFidelityGroupTimeline.Raw(1.0,.5,"out")),0.0,StudioFidelityGroupTimeline.Gate())
        val t=f.stitch(listOf(StudioFidelityGroupTimeline.Scene(.00075,p.rows)))
        assertEquals(1,t.size);assertEquals(1L,t.single().startMs);assertEquals(101L,t.single().endMs)
        assertFalse(f.exportEnabled)
    }
}
