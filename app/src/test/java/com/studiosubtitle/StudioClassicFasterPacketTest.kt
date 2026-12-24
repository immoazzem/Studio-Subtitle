package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterPacketTest {
    private fun bytes()=requireNotNull(javaClass.getResourceAsStream("/faster-wire-fixture.bin")).use{it.readBytes()}
    private fun geometry()=listOf(StudioClassicFasterPacket.Geometry(0,320),StudioClassicFasterPacket.Geometry(320,16000),
        StudioClassicFasterPacket.Geometry(16320,512))
    private fun reject(body:()->Unit){try{body();fail("Unsafe Faster packet accepted")}catch(_:IllegalArgumentException){}}
    private fun mutate(offset:Int,value:Int)=bytes().also{ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(offset,value)}
    @Test fun independentlyParsesNativeThreeWindowWireFixture(){
        val batch=StudioClassicFasterPacket.parse(bytes(),geometry())
        assertEquals(3,batch.rows.size)
        val a=batch.rows[0];val b=batch.rows[1];val c=batch.rows[2]
        assertEquals(listOf(50364,10,50365),a.rawIds)
        assertEquals(listOf(10),a.input.text)
        assertEquals(listOf(.75f),a.input.probabilities)
        assertEquals(100,a.input.frames)
        assertEquals(0L,a.input.seekFrame)
        assertEquals(1 to 49,a.input.path.last())
        assertEquals(listOf(50364,20,50365,50365,21),b.rawIds)
        assertEquals(listOf(20),b.input.text)
        assertEquals(listOf(21),b.deferredText)
        assertEquals(2L,b.input.seekFrame)
        assertTrue(c.rawIds.isEmpty());assertTrue(c.input.text.isEmpty());assertTrue(c.input.path.isEmpty())
        assertFalse(batch.allCommitted)
    }

    @Test fun rejectsAllWireCorruptionAndIndependentGeometryMismatch(){
        val g=geometry()
        for((off,value) in listOf(0 to 1,4 to 16,8 to 9,12 to 1,16 to 1,24 to 0,28 to Float.NaN.toRawBits(),
            32 to .9f.toRawBits(),36 to 2f.toRawBits(),40 to 1,44 to 224,48 to 51865,68 to 200,72 to 224,
            76 to 1,96 to 10,112 to 22,116 to 1,124 to 2f.toRawBits(),132 to 1,140 to 0))
            reject{StudioClassicFasterPacket.parse(mutate(off,value),g)}
        reject{StudioClassicFasterPacket.parse(bytes()+byteArrayOf(0),g)}
        for(n in listOf(0,3,15,16,44,47,80,128,512,1159)){
            val truncated=bytes().copyOf(n)
            if(n>=8)ByteBuffer.wrap(truncated).order(ByteOrder.LITTLE_ENDIAN).putInt(4,n)
            reject{StudioClassicFasterPacket.parse(truncated,g)}
        }
        reject{StudioClassicFasterPacket.parse(bytes(),g.dropLast(1))}
        reject{StudioClassicFasterPacket.parse(bytes(),g.mapIndexed{i,x->if(i==1)x.copy(offsetSamples=319)else x})}
    }

    @Test fun cancelDuringPacketValidationIsNotConvertedToPartialResult(){
        val stop=java.io.IOException("cancel")
        try{StudioClassicFasterPacket.parse(bytes(),geometry()){throw stop};fail("cancel ignored")}
        catch(e:java.io.IOException){assertSame(stop,e)}
    }
}
