package com.studiosubtitle
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class StudioClassicTerminalOverhangTest {
    private val raw get()=StudioClassicLongTrial.parsePacket(File("actual-boundary-raw.ctl1").readBytes())
    @Test fun actualRawTerminalAcceptedButLegacyStrict() {
        val p=StudioClassicCommittedAlignment.plan(raw.ids,1996)
        assertEquals(41,p.text.size);assertTrue(p.pending.isEmpty());assertTrue(p.terminal);assertEquals(1996,p.nextFrame)
        val step=StudioClassicSeek.advanceCommitted(1904,3900,raw.ids)
        assertEquals(3900L,step.nextFrame);assertEquals(3904L,step.segments.single().endFrame)
        assertEquals(raw.ids,step.segments.single().tokens)
        assertThrows(RuntimeException::class.java){StudioClassicSeek.advance(1904,3900,raw.ids)}
    }
    @Test fun scopeAllowsOnlyFinalTerminalOverhang() {
        val cut=listOf(50364,1,50414,50414,2,51364)
        val p=StudioClassicCommittedAlignment.plan(cut,1996)
        assertEquals(listOf(1,2),p.text);assertEquals(1996,p.nextFrame);assertTrue(p.terminal)
        assertEquals(2000L,StudioClassicSeek.advanceCommitted(0,1996,cut).segments.last().endFrame)
        for(ids in listOf(listOf(50364,1,51365),listOf(50364,1,51364,51364,2),
            listOf(50364,1,51364,51364,2,51364),listOf(50364,1,51364,51363,2,51364),
            listOf(50364,51364),listOf(50364,1,51364,51364),listOf(50364,1,51865))){
            assertThrows(RuntimeException::class.java){StudioClassicCommittedAlignment.plan(ids,1996)}
            assertThrows(RuntimeException::class.java){StudioClassicSeek.advanceCommitted(0,1996,ids)}
        }
    }
    @Test fun measuredTimingRemainsBoundedNotClampedOrInvented() {
        val frames=1996
        val g=StudioClassicLongTrial.Packet(listOf(50364,11,51364),-.1f,.2f,false,false)
        val p=StudioClassicCommittedAlignment.plan(g.ids,frames)
        val path=(0..997).map{0 to it}+listOf(1 to 997)
        val a=StudioClassicCommittedAlignment.Result(g,frames,p,listOf(.8f),path)
        val w=StudioClassicBalancedWords.CommittedResult(a,StudioClassicBalancedWords.mapCommitted(a){"日".toByteArray()})
        val measured=StudioClassicCommittedTiming.measure(w,1904,19.04)
        assertEquals(3900L,measured.nextFrame)
        assertEquals(3904L,measured.smoothing.segments.single().allocation.input.endFrame)
        assertTrue(measured.smoothing.segments.single().endSeconds<=39.0)
        assertEquals(listOf(11),measured.smoothing.segments.flatMap{it.words}.flatMap{it.slot.merged.ids})
        val forged=a.copy(path=path+listOf(1 to 998))
        assertThrows(RuntimeException::class.java){StudioClassicBalancedWords.mapCommitted(forged){"日".toByteArray()}}
    }
}

