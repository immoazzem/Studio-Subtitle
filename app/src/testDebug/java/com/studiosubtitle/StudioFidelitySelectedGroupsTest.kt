package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelitySelectedGroupsTest {
    private fun prepared():StudioClassicFidelityPlan.Prepared {
        val pcm=FloatArray(16000);val sens=StudioClassicFidelityPlan.Sensitivity.AGGRESSIVE
        fun group(lo:Int,hi:Int):StudioClassicFidelityPlan.Group {
            val a=lo/16000.0;val b=hi/16000.0;val stamp=StudioClassicFidelityPlan.RawTimestamp(a,b)
            val seg=StudioClassicFidelityPlan.Segment(a,b,lo.toLong(),hi.toLong(),stamp,.9f)
            return StudioClassicFidelityPlan.Group(listOf(seg),a,b,lo.toLong(),hi.toLong())
        }
        val groups=listOf(group(2000,4000),group(9000,13000))
        val scene=StudioClassicFidelityPlan.Scene(StudioClassicFidelityPlan.Slice(0,0.0,1.0,0,16000),
            StudioClassicFidelityPlan.VadPlan(16000,sens,booleanArrayOf(),emptyList(),groups.flatMap{it.segments},groups))
        return StudioClassicFidelityPlan.Prepared(16000,sens,listOf(scene),pcm)
    }

    @Test fun missingSecondGroupIsNotACompleteResult() {
        val silence=StudioFidelitySelectedGroups.GroupResult(emptyList(),1)
        val failure=assertThrows(IllegalStateException::class.java) {
            StudioFidelitySelectedGroups.collectAll(prepared()){if(it.size==2000)silence else null}
        }
        assertTrue(failure.message.orEmpty().contains("group",ignoreCase=true))
    }

    @Test fun realSilenceIsValidAndRawWordsStayOnGroupClock() {
        val w=StudioFidelityWordPost.Word("test",.02,.16,.88)
        val seg=StudioFidelityMultiWindow.Output(0,0,"test",listOf(10),.02,.16,listOf(w))
        val spoken=StudioFidelitySelectedGroups.GroupResult(listOf(StudioFidelitySelectedGroups.Segment(seg,-.1)),1)
        val silent=StudioFidelitySelectedGroups.GroupResult(emptyList(),1)
        val output=StudioFidelitySelectedGroups.collectAll(prepared()){if(it.size==2000)silent else spoken}.timeline
        assertEquals(2,output.raw.size);assertSame(spoken,output.raw.last().raw)
        assertEquals(.02,w.start,0.0);assertEquals(582,output.cues.single().startMs)
        assertFalse(output.exportEnabled)
    }
}
