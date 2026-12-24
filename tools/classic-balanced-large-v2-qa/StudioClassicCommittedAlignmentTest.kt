package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class StudioClassicCommittedAlignmentTest {
    private fun fixture(name:String)=File(name+".cta2").readBytes()
    private fun changed(bytes:ByteArray,offset:Int,value:Int)=bytes.copyOf().also{
        ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(offset,value)
    }
    private fun bad(bytes:ByteArray,frames:Int) {
        assertThrows(RuntimeException::class.java){StudioClassicCommittedAlignment.parse(bytes,frames)}
    }
    @Test fun realTerminalPreservesGenerationAndExactAlignment() {
        val original=StudioClassicBalancedAlignment.parse(File("actual-neutral-int8.cta1").readBytes(),900)
        val result=StudioClassicCommittedAlignment.parse(fixture("actual-terminal"),900)
        assertEquals(original.generation,result.generation)
        assertEquals(original.path,result.path)
        assertEquals(original.probabilities,result.probabilities)
        assertEquals(44,result.plan!!.text.size)
        assertTrue(result.plan.terminal);assertEquals(900,result.plan.nextFrame);assertTrue(result.plan.pending.isEmpty())
    }
    @Test fun partialRetainsTailAndUsesFullOddFrameExtent() {
        val r=StudioClassicCommittedAlignment.parse(fixture("partial"),201)
        assertEquals(listOf(50364,11,50414,50414,22),r.generation.ids)
        assertEquals(listOf(11),r.plan!!.text);assertEquals(listOf(22),r.plan.pending)
        assertEquals(100,r.plan.nextFrame);assertFalse(r.plan.terminal)
        assertEquals(listOf(.8f),r.probabilities);assertEquals(1 to 99,r.path.last())
    }
    @Test fun explicitPendingOnlyAndEmptyAreNotNoSpeech() {
        val r=StudioClassicCommittedAlignment.parse(fixture("pending-only"),8)
        assertTrue(r.plan!!.text.isEmpty());assertEquals(listOf(11),r.plan.pending);assertEquals(2,r.plan.nextFrame)
        assertTrue(r.path.isEmpty());assertFalse(r.generation.noSpeech)
        val empty=StudioClassicCommittedAlignment.parse(fixture("empty"),8)
        assertTrue(empty.plan!!.text.isEmpty());assertTrue(empty.plan.pending.isEmpty());assertEquals(8,empty.plan.nextFrame)
        assertFalse(empty.generation.noSpeech)
    }
    @Test fun capAndSubstrideKeepRawWithoutPlan() {
        val cap=StudioClassicCommittedAlignment.parse(fixture("capped"),201)
        assertTrue(cap.generation.capped);assertEquals(444,cap.generation.ids.size);assertNull(cap.plan);assertTrue(cap.path.isEmpty())
        val sub=StudioClassicCommittedAlignment.parse(fixture("substride"),1)
        assertEquals(listOf(11),sub.generation.ids);assertNull(sub.plan);assertTrue(sub.probabilities.isEmpty())
    }
    @Test fun versionsAndCallerExtentAreDistinct() {
        val p=fixture("partial");bad(p,200);bad(File("actual-neutral-int8.cta1").readBytes(),900)
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAlignment.parse(p,201)}
    }
    @Test fun rejectForgedHeaderMetadataAndLengths() {
        val p=fixture("partial")
        for((o,v) in listOf(0 to 0,4 to 20,8 to 200,12 to 0,12 to 2,12 to 3,12 to 7,16 to 201,20 to 2,24 to 0,28 to 0,28 to Int.MAX_VALUE))bad(changed(p,o,v),201)
        bad(p.copyOf(p.size-1),201);bad(p+byteArrayOf(0),201)
        bad(changed(fixture("capped"),12,1),201);bad(changed(fixture("substride"),16,1),1)
    }
    @Test fun rejectRawTailMutationAndNoSpeechFlags() {
        val p=fixture("partial");bad(changed(p,36,2),201);bad(changed(p,36,1),201)
        bad(changed(p,32+20+4*4,50266),201);bad(changed(p,32+20+4*3,50564),201)
    }
    @Test fun rejectsCorruptAlignment() {
        val p=fixture("partial");val prob=32+20+4*5
        bad(changed(p,prob,Float.NaN.toRawBits()),201)
        bad(changed(p,prob,1.1f.toRawBits()),201)
        bad(changed(p,p.size-4,49),201);bad(changed(p,p.size-8,2),201)
        bad(changed(p,prob+4,1),201)
    }
}
