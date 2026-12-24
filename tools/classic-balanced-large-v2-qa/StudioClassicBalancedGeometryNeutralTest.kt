package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

/** Real licensed neutral PCM geometry; decoder packet is synthetic, not ASR evidence. */
class StudioClassicBalancedGeometryNeutralTest {
    @Test fun exactNeutralPcmAndFractionalVadViewReachNativeInputUnchanged() {
        val bytes = File(requireNotNull(System.getProperty("studio.qa.neutralPcm"))).readBytes()
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
        assertEquals("826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd", digest)
        assertEquals(144000 * 4, bytes.size)
        val audio = FloatArray(bytes.size / 4)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(audio)
        for (start in listOf(0, 1, 159)) {
            val reads = mutableListOf<Pair<Long, Int>>()
            val r = StudioClassicBalancedMultiTrial.run(audio.size.toLong(),
                listOf(StudioClassicSpeechMap.Span(start.toLong(), audio.size.toLong())),
                { at, count -> reads += at to count; audio.copyOfRange(at.toInt(), at.toInt() + count) },
                { pcm ->
                    assertArrayEquals(audio.copyOfRange(start, audio.size), pcm, 0f)
                    val frames = pcm.size / 160
                    val ids = listOf(50364, 11, 50364 + frames / 2)
                    val path = mutableListOf(0 to 0)
                    var col = 0
                    while (col < 40) path += 0 to ++col
                    path += 1 to col
                    while (col < frames / 2 - 1) path += 1 to ++col
                    val raw = StudioClassicCommittedAlignment.Result(
                        StudioClassicLongTrial.Packet(ids, -.1f, .2f, false, false),
                        frames, StudioClassicCommittedAlignment.plan(ids, frames), listOf(.8f), path)
                    StudioClassicBalancedWords.CommittedResult(raw,
                        StudioClassicBalancedWords.mapCommitted(raw) { "日".toByteArray() })
                })
            assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE, r.status)
            assertEquals(listOf(start.toLong() to audio.size - start), reads)
            assertEquals((audio.size - start) / 160L, r.consumedFrames)
            assertTrue(r.cues.single().endMs <= audio.size / 16)
        }
    }
}
