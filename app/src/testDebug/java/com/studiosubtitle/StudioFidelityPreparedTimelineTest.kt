package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityPreparedTimelineTest {
    @Test fun usesPublishedSceneAndGroupClocksButPreservesRawWordDiagnostics() {
        val p=StudioClassicFidelityPlan
        val pcm=FloatArray(48000){(it%16)/16f}
        val s=StudioClassicFidelityPlan.Sensitivity.AGGRESSIVE
        val stamp=StudioClassicFidelityPlan.RawTimestamp(.013099,.125099)
        val seg=StudioClassicFidelityPlan.Segment(stamp.startSeconds,stamp.endSeconds,209,2001,stamp,.9f)
        val group=StudioClassicFidelityPlan.Group(listOf(seg),seg.startSeconds,seg.endSeconds,209,2001)
        val vad=StudioClassicFidelityPlan.VadPlan(20000,s,booleanArrayOf(),listOf(stamp),listOf(seg),listOf(group))
        val slice=StudioClassicFidelityPlan.Slice(0,.612,.612+1.25,9792,29792)
        val prepared=StudioClassicFidelityPlan.Prepared(pcm.size.toLong(),s,listOf(StudioClassicFidelityPlan.Scene(slice,vad)),pcm)
        data class RawDiagnostic(val rawWordStart:Double,val items:List<StudioFidelityGroupTimeline.Raw>)
        val raw=RawDiagnostic(.04,listOf(StudioFidelityGroupTimeline.Raw(.04,.22,"✅",-.2)))
        val out=StudioFidelityPreparedTimeline.collect(prepared,decode={audio->
            assertTrue(audio.contentEquals(pcm.copyOfRange(9792+209,9792+2001)));raw
        },rows={it.items})
        assertSame(raw,out.raw.single().raw);assertEquals(.04,out.raw.single().raw.rawWordStart,0.0)
        assertEquals(.04+stamp.startSeconds,out.scenes.single().rows.single().start,0.0)
        assertEquals(665,out.cues.single().startMs);assertEquals(845,out.cues.single().endMs)
        assertFalse(out.exportEnabled);assertFalse(prepared.subtitleExportAllowed)
    }
}
