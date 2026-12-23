package com.studiosubtitle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedAlignmentTest {
    private fun packet(ids: List<Int>,flags:Int=0,probs:List<Float> = emptyList(),
                       rows:List<Pair<Int,Int>> = emptyList()):ByteArray {
        val b=ByteBuffer.allocate(16+20+4*ids.size+4*probs.size+8*rows.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x31415443).putInt(20+4*ids.size).putInt(probs.size).putInt(rows.size)
        b.putInt(0x314c5443).putInt(flags).putInt(ids.size).putFloat(-.1f).putFloat(.2f)
        ids.forEach { b.putInt(it) };probs.forEach { b.putFloat(it) };rows.forEach { b.putInt(it.first).putInt(it.second) }
        return b.array()
    }
    private val ids=listOf(50364,10,11,50370)
    private val probs=listOf(.5f,.9f)
    private val rows=listOf(0 to 0,0 to 1,1 to 1,2 to 2,2 to 3)
    @Test fun completePathAndGenuineTokens() {
        val r=StudioClassicBalancedAlignment.parse(packet(ids,probs=probs,rows=rows),8)
        assertEquals(ids,r.generation.ids);assertEquals(probs,r.probabilities);assertEquals(rows,r.path)
    }
    @Test fun rejectsMissingOrBogusPathAndProbability() {
        val wrong=listOf(packet(ids),packet(ids,probs=probs,rows=rows.dropLast(1)),
            packet(ids,probs=probs,rows=listOf(0 to 0,2 to 3)),
            packet(ids,probs=listOf(.5f,Float.NaN),rows=rows),
            packet(ids,probs=probs,rows=rows)+byteArrayOf(1),
            packet(ids,probs=probs,rows=rows,flags=2))
        wrong.forEach { assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAlignment.parse(it,8)} }
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAlignment.parse(packet(ids,probs=probs,rows=rows),6)}
    }
    @Test fun onlyLegitimateAbsentAlignment() {
        assertTrue(StudioClassicBalancedAlignment.parse(packet(listOf(50364,50370)),8).path.isEmpty())
        assertTrue(StudioClassicBalancedAlignment.parse(packet(List(444){10},flags=1),8).path.isEmpty())
        assertTrue(StudioClassicBalancedAlignment.parse(packet(ids),1).path.isEmpty())
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAlignment.parse(packet(ids,probs=probs,rows=rows,flags=1),8)}
    }
}
