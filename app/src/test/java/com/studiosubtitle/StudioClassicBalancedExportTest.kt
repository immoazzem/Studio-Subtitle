package com.studiosubtitle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedExportTest {
    private fun fixture(ids: List<Int> = listOf(50364,1,2,50404), first:String=" 日本", second:String="語 "):StudioClassicBalancedWords.Result {
        val n=ids.count{it<50257}
        require(n==2 || n==0)
        val path=if(n==0) emptyList() else (0..10).map{0 to it}+(10..40).map{1 to it}+(40..49).map{2 to it}
        val ctlBytes=20+4*ids.size
        val b=ByteBuffer.allocate(16+ctlBytes+n*4+path.size*8).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x31415443).putInt(ctlBytes).putInt(n).putInt(path.size)
        b.putInt(0x314c5443).putInt(0).putInt(ids.size).putFloat(.5f).putFloat(.1f)
        ids.forEach{b.putInt(it)};repeat(n){b.putFloat(.5f)};path.forEach{b.putInt(it.first).putInt(it.second)}
        val raw=StudioClassicBalancedAlignment.parse(b.array(),100)
        val words=StudioClassicBalancedWords.map(raw){id->(if(id==1) first else second).toByteArray(Charsets.UTF_8)}
        return StudioClassicBalancedWords.Result(raw,words)
    }
    @Test fun serializedJapaneseAndSpacingFromActualCta1() {
        val raw=fixture();val r=StudioClassicBalancedExport.render(raw,16000)
        assertEquals(StudioClassicBalancedExport.Status.COMPLETE,r.status)
        assertSame(raw,r.raw)
        assertEquals(listOf(Cue(0,800," 日本語 ")),r.cues)
        assertEquals("1\n00:00:00,000 --> 00:00:00,800\n 日本語 \n",r.srt)
    }
    @Test fun rejectsPartialTailFallbackAndCrossBoundary() {
        val inputs=listOf(fixture(listOf(50364,1,50374,50374,2)),fixture(listOf(1,2)),fixture(listOf(50364,1,50374,50374,2,50404),"語","。"))
        inputs.forEach { assertThrows(RuntimeException::class.java){StudioClassicBalancedExport.render(it,16000)} }
    }
    @Test fun emptyIsExplicitNotProvenSilence() {
        val raw=fixture(emptyList());val r=StudioClassicBalancedExport.render(raw,16000)
        assertEquals(StudioClassicBalancedExport.Status.EMPTY_DECODE,r.status);assertEquals("",r.srt);assertNull(r.smoothing)
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedExport.render(raw.copy(raw=raw.raw.copy(generation=raw.raw.generation.copy(noSpeech=true))),16000)}
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedExport.render(fixture(listOf(50364,50404)),16000)}
    }
    @Test fun noLossOrInvalidBoundsEvenWhenSerializerWouldFilter() {
        val raw=fixture()
        assertThrows(RuntimeException::class.java){StudioClassicBalancedExport.render(raw.copy(words=raw.words.dropLast(1)),16000)}
        assertThrows(RuntimeException::class.java){StudioClassicBalancedExport.render(raw.copy(words=listOf(raw.words.first().copy(endMs=600),raw.words.last())),16000)}
        assertThrows(RuntimeException::class.java){StudioClassicBalancedExport.render(raw.copy(words=listOf(raw.words.first(),raw.words.last().copy(endMs=1001))),16000)}
        assertThrows(RuntimeException::class.java){StudioClassicBalancedExport.render(fixture(first="語\r\n\r\n"),16000)}
        assertThrows(RuntimeException::class.java){StudioClassicBalancedExport.render(raw.copy(raw=raw.raw.copy(generation=raw.raw.generation.copy(capped=true))),16000)}
    }
    @Test fun rejectsBadSamplesBeforeModelAndCancels() {
        val dir=Files.createTempDirectory("balanced-srt-missing").toFile()
        try {
            val e=assertThrows(IllegalArgumentException::class.java){ StudioClassicBalancedExport.decodeVerified(dir,FloatArray(321)) }
            assertTrue(e.message.orEmpty().contains("10ms-aligned"))
            val missing=assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedExport.decodeVerified(dir,FloatArray(320))}
            assertTrue(missing.message.orEmpty().contains("model download is incomplete"))
            assertThrows(IllegalStateException::class.java){ StudioClassicBalancedExport.render(fixture(),16000){error("stop")} }
        } finally {dir.deleteRecursively()}
    }
}
