package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class TinyCueDeliveryTest {
    private val seed = listOf(Cue(120,730,"朝です。"), Cue(880,1120,"𠮷 <&>"))
    private fun fixture(file: File) = requireNotNull(javaClass.getResourceAsStream("/tiny-unpack-controls/" + file.name)).use { it.readBytes() }
    private fun exercise(mode: String) {
        val root=Files.createTempDirectory("cue-delivery").toFile()
        try {
            val scratch=File(root,mode+"-確認𠮷").apply { check(mkdir()) }
            val model=File(root,"ja.tzf.gz").apply { writeBytes(fixture(this)) }
            val vad=File(root,"silero_vad.onnx.gz").apply { writeBytes(fixture(this)) }
            val n=32017
            val pcm=ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            fun four(s:String) { pcm.put(s.toByteArray(Charsets.US_ASCII)) }
            four("RIFF"); pcm.putInt(36+2*n); four("WAVE"); four("fmt "); pcm.putInt(16)
            pcm.putShort(1); pcm.putShort(1); pcm.putInt(16000); pcm.putInt(32000); pcm.putShort(2); pcm.putShort(16)
            four("data"); pcm.putInt(2*n); repeat(n) { pcm.putShort((if (it%2==0) 8192 else -16384).toShort()) }
            val wav=File(root,"audio.wav").apply { writeBytes(pcm.array()) }
            val phases=mutableListOf<String>()
            val batches=mutableListOf<List<Cue>>()
            var live=StudioLiveTranscript("qa")
            val result=runCatching {
                StudioTinyAsr.transcribe(wav,model,vad,scratch,{},{stage,_-> phases += stage},{chunk->
                    batches.add(chunk.toList()); live=live.append(chunk)
                })
            }
            assertTrue(scratch.listFiles()!!.isEmpty())
            assertArrayEquals(pcm.array(),wav.readBytes())
            assertArrayEquals(fixture(model),model.readBytes()); assertArrayEquals(fixture(vad),vad.readBytes())
            assertEquals(2,phases.count { it=="Transcribing Japanese · TinyASR" })
            if (mode=="ok") {
                val expected=seed+Cue(1222,2002,"終わり。")
                val cues=result.getOrThrow()
                assertEquals(expected,cues); assertEquals(expected.map { listOf(it) },batches)
                assertEquals(expected,live.recent); assertEquals(3,live.total); assertEquals("TinyASR Japanese ready",phases.last())
                val srt="1\n00:00:00,120 --> 00:00:00,730\n朝です。\n\n2\n00:00:00,880 --> 00:00:01,120\n𠮷 <&>\n\n3\n00:00:01,222 --> 00:00:02,002\n終わり。\n"
                val vtt="WEBVTT\n\n00:00:00.120 --> 00:00:00.730\n朝です。\n\n00:00:00.880 --> 00:00:01.120\n𠮷 &lt;&amp;&gt;\n\n00:00:01.222 --> 00:00:02.002\n終わり。\n\n"
                val style=StudioCaptionStyle.forLook(StudioLook.CLEAN_PILL)
                fun export(k: StudioSidecar) = studioSidecar(k,cues,style,.5f,.5f,1f)
                assertEquals(srt,Subtitle.srt(cues,preserveRecognizerSpacing=true))
                assertEquals(StudioEditorExport("srt","application/x-subrip",srt),export(StudioSidecar.SRT))
                assertEquals(StudioEditorExport("vtt","text/vtt",vtt),export(StudioSidecar.VTT))
                val ass=export(StudioSidecar.ASS)
                assertEquals("ass",ass.extension); assertEquals("text/plain",ass.mime)
                assertEquals(listOf("Dialogue: 0,0:00:00.12,0:00:00.73,Studio,,0,0,0,,{\\pos(360,360)}朝です。",
                    "Dialogue: 0,0:00:00.88,0:00:01.12,Studio,,0,0,0,,{\\pos(360,360)}𠮷 <&>",
                    "Dialogue: 0,0:00:01.22,0:00:02.00,Studio,,0,0,0,,{\\pos(360,360)}終わり。"),
                    ass.body.lineSequence().filter { it.startsWith("Dialogue:") }.toList())
                println("DELIVERY ok previews=3 cues=3 pcm=32000+17 endpoint=2002 rawSrt=exact editedSrt=exact vtt=exact ass=3")
            } else {
                val err=result.exceptionOrNull()
                assertTrue("unexpected final result: "+err, err is IllegalArgumentException)
                if(mode=="overlap") assertTrue(err!!.message!!.contains("overlapping"))
                assertNull(result.getOrNull()); assertEquals(seed,live.recent); assertEquals(2,live.total)
                assertEquals(seed.map { listOf(it) },batches); assertFalse(phases.contains("TinyASR Japanese ready"))
                println("DELIVERY "+mode+" previews=2 completedResult=false ready=false")
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun wordsThroughLiveAndExport() = exercise("ok")
    @Test fun lateOutOfOrderRefusesFinal() = exercise("overlap")
    @Test fun badFinalJoinTypeRefusesFinal() = exercise("badjoin")
}
