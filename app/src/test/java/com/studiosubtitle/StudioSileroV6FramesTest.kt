package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class StudioSileroV6FramesTest {
    private fun fixture(count: Int, batch: Int): FloatArray {
        val pcm = FloatArray(count) { ((it%63)+1)/64f }
        val out = mutableListOf<FloatArray>()
        var next = 0L
        StudioSileroV6Frames.visit(count.toLong(),{ at,n -> pcm.copyOfRange(at.toInt(),at.toInt()+n) },batch) { at,n,data ->
            assertEquals(next,at)
            assertEquals(n*576,data.size)
            out += data
            next += n
        }
        return out.flatMap { it.toList() }.toFloatArray()
    }

    @Test fun alignedSentinelAndCrossBatchContext() {
        val data=fixture(1024,1)
        assertEquals(3*576,data.size)
        assertTrue(data.take(64).all { it==0f })
        assertArrayEquals(data.copyOfRange(512,576),data.copyOfRange(576,640),0f)
        assertArrayEquals(data.copyOfRange(1088,1152),data.copyOfRange(1152,1216),0f)
        assertTrue(data.drop(1216).all { it==0f })
        assertArrayEquals(data,fixture(1024,4),0f)
    }

    @Test fun pinsUpstreamFinalFrameMutationAndEmptyPadding() {
        val data=fixture(511,1)
        assertTrue(data.copyOfRange(64,512).all { it>0f })
        assertTrue(data.drop(512).all { it==0f })
        assertArrayEquals(FloatArray(576),fixture(0,1),0f)
    }

    @Test fun rejectsShortReadsAndHonorsCancellation() {
        assertThrows(IllegalStateException::class.java) {
            StudioSileroV6Frames.visit(512,{ _,_->FloatArray(511) }) { _,_,_->error("must not consume") }
        }
        assertThrows(CancellationException::class.java) {
            StudioSileroV6Frames.visit(512,{ _,_->error("must not read") },checkCancelled={ throw CancellationException() }) { _,_,_->}
        }
    }
}
