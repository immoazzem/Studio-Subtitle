package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class StudioClassicBalancedWordsTest {
    private fun aligned(ids:List<Int>, rows:List<Pair<Int,Int>>, probs:List<Float>, frames:Int):StudioClassicBalancedAlignment.Result {
        val b=ByteBuffer.allocate(16+20+ids.size*4+probs.size*4+rows.size*8).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x31415443).putInt(20+ids.size*4).putInt(probs.size).putInt(rows.size)
        b.putInt(0x314c5443).putInt(0).putInt(ids.size).putFloat(-.1f).putFloat(.2f)
        ids.forEach{b.putInt(it)};probs.forEach{b.putFloat(it)};rows.forEach{b.putInt(it.first).putInt(it.second)}
        return StudioClassicBalancedAlignment.parse(b.array(),frames)
    }
    @Test fun rustCompatibleUtf8() {
        fun cp(vararg n:Int) = StudioClassicBalancedWords.lossy(n.map{it.toByte()}.toByteArray()).toList()
        assertEquals(listOf(0x3042),cp(0xE3,0x81,0x82))
        assertEquals(listOf(0xFFFD,0xFFFD,0xFFFD),cp(0xED,0xA0,0x80))
        assertEquals(listOf(0xFFFD),cp(0xE3,0x81))
        assertEquals(listOf(0x1F600,0xFFFD),cp(0xF0,0x9F,0x98,0x80,0xEF,0xBF,0xBD))
    }
    @Test fun measuredGroupingAndZeroDuration() {
        val map=mapOf(1 to byteArrayOf(0xE3.toByte()),2 to byteArrayOf(0x81.toByte()),3 to byteArrayOf(0x82.toByte()),4 to byteArrayOf(65))
        val ids=listOf(50364,1,2,3,4,50365)
        // n=4, frames=4 => encoder cols=2; vertical DTW steps retain zero-duration word.
        val path=listOf(0 to 0,1 to 0,2 to 0,3 to 0,4 to 1)
        val result=aligned(ids,path,listOf(.1f,.2f,.3f,.8f),4)
        val words=StudioClassicBalancedWords.map(result){map.getValue(it)}
        assertEquals(listOf("あ","A"),words.map{it.text})
        assertEquals(listOf(1,2,3),words.first().ids)
        assertEquals(0,words.first().startMs);assertEquals(0,words.first().endMs)
        assertEquals(.2,words.first().confidence,1e-7)
        assertEquals(0,words.last().startMs);assertEquals(20,words.last().endMs)
    }
    @Test fun refusesIncompleteUnicodeInsteadOfLosingTokens() {
        val data=mapOf(1 to byteArrayOf(0xE3.toByte()),2 to byteArrayOf(0x81.toByte()))
        val r=aligned(listOf(1,2),listOf(0 to 0,1 to 1,2 to 2),listOf(.5f,.6f),6)
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedWords.map(r){data.getValue(it)}}
    }
    @Test fun corruptVocabRejected() {
        val file=File.createTempFile("bad-vocab",".txt")
        try{file.writeText("invalid");assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedWords.loadVocabulary(file)}}finally{file.delete()}
    }
    @Test fun verifiedWordsEntryFailsBeforeNativeForAbsentModel() {
        val dir=java.nio.file.Files.createTempDirectory("balanced-words-missing").toFile()
        try {
            val e=assertThrows(IllegalArgumentException::class.java) {
                StudioClassicBalancedNative.decodeWordsVerified(dir,FloatArray(320))
            }
            assertTrue(e.message.orEmpty().contains("model download is incomplete"))
        } finally {dir.deleteRecursively()}
    }
}
