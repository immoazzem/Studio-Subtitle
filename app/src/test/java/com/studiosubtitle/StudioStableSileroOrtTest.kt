package com.studiosubtitle

import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.io.IOException

class StudioStableSileroOrtTest {
    @Test fun boundedFramesPreserveContextAndPartialRow() {
        val src=FloatArray(1025){(it%19)/20f}
        val rows=mutableListOf<FloatArray>()
        StudioStableSileroOrt.visitFrames(src.size.toLong(),{ offset,count->src.copyOfRange(offset.toInt(),offset.toInt()+count) }) { i,frame ->
            assertEquals(rows.size,i)
            rows.add(frame.copyOf())
        }
        assertEquals(3,rows.size)
        assertArrayEquals(FloatArray(64), rows[0].copyOfRange(0,64),0f)
        assertArrayEquals(src.copyOfRange(0,512),rows[0].copyOfRange(64,576),0f)
        assertArrayEquals(src.copyOfRange(448,512),rows[1].copyOfRange(0,64),0f)
        assertArrayEquals(src.copyOfRange(512,1024),rows[1].copyOfRange(64,576),0f)
        assertArrayEquals(src.copyOfRange(960,1024),rows[2].copyOfRange(0,64),0f)
        assertEquals(src.last(),rows[2][64],0f)
        assertArrayEquals(FloatArray(511),rows[2].copyOfRange(65,576),0f)
    }

    @Test fun exactRowsNoSentinelAndZeroNoRead() {
        for(n in listOf(0,1,511,512,513,1024)){
            var calls=0
            StudioStableSileroOrt.visitFrames(n.toLong(),{ _,count->FloatArray(count) }) { i,_->
                assertEquals(calls++,i)
            }
            assertEquals((n+511)/512,calls)
        }
    }

    @Test fun failsClosedOnInvalidInputAndCancel() {
        fun invalid(body:()->Unit){try{body();fail("Expected validation rejection")}catch(_:IllegalArgumentException){}}
        invalid { StudioStableSileroOrt.visitFrames(1,{_,_->floatArrayOf(Float.NaN)}){_,_->} }
        invalid { StudioStableSileroOrt.visitFrames(1,{_,_->floatArrayOf(1.1f)}){_,_->} }
        invalid { StudioStableSileroOrt.visitFrames(1,{_,_->floatArrayOf()}){_,_->} }
        invalid { StudioStableSileroOrt.visitFrames(120L*16000+1,{_,n->FloatArray(n)}){_,_->} }
        val stop=IOException("cancel")
        try {
            StudioStableSileroOrt.visitFrames(513,{_,n->FloatArray(n)}, {throw stop}) {_,_->fail("unexpected inference")}
            fail("cancel was ignored")
        }catch(e:IOException){assertSame(stop,e)}
    }

    @Test fun corruptOrMissingModelRejectedWithoutSession() {
        val temp=File.createTempFile("stable-silero-test",".onnx")
        try {
            temp.writeBytes(ByteArray(16))
            try{StudioStableSileroOrt.verifiedBytes(temp){};fail("accepted wrong size")}catch(_:IllegalArgumentException){}
            temp.writeBytes(ByteArray(2204103))
            try{StudioStableSileroOrt.verifiedBytes(temp){};fail("accepted wrong checksum")}catch(_:IllegalArgumentException){}
        } finally { temp.delete() }
    }
}
