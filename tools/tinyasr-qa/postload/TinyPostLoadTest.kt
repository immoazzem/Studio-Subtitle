package com.studiosubtitle

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.MalformedInputException
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.junit.Assert.*
import org.junit.Test

// Called only by the fixture JNI library on the worker thread. Not shipped or packaged.
object PostLoadScript {
    lateinit var mode: String
    lateinit var held: CountDownLatch
    lateinit var release: CountDownLatch
    val events = mutableListOf<String>()
    var finished = false
    var count = 0
    fun reset(m: String) {
        mode = m; held = CountDownLatch(1); release = CountDownLatch(1)
        events.clear(); finished = false; count = 0
    }
    @JvmStatic fun open(a: String, v: String, t: Int): Long {
        assertEquals("ja.tzf", File(a).name); assertEquals(786557L, File(a).length())
        assertEquals("silero_vad.onnx", File(v).name); assertEquals(656003L, File(v).length())
        assertTrue(t in 1..4)
        events += "open"; return if (mode == "openFail") 0L else 101L
    }
    @JvmStatic fun newFile(model: Long): Long {
        assertEquals(101L, model); events += "newFile"; return if (mode == "sessionFail") 0L else 202L
    }
    @JvmStatic fun push(s: Long, pcm: FloatArray) {
        assertEquals(202L,s); events += "push:" + pcm.size
        for (sample in pcm) {
            val expected = ((count * 97 - 11000).toShort()).toFloat() / 32768f
            check(expected == sample) { "PCM sample mismatch at " + count }
            count++
        }
    }
    @JvmStatic fun next(s: Long): ByteArray? {
        assertEquals(202L,s); events += "next"
        if (!finished) return null
        if (mode == "stopResult") {
            held.countDown(); check(release.await(20, SECONDS))
        }
        return if (mode == "badResult" || mode == "stopResult") byteArrayOf(0xC3.toByte(), 0x28) else null
    }
    @JvmStatic fun finish(s: Long) {
        assertEquals(202L,s); events += "finish"; finished = true
        if (mode == "finishFail") throw IOException("scripted finalization error")
    }
    @JvmStatic fun closeFile(s:Long) { assertEquals(202L,s); events += "closeFile" }
    @JvmStatic fun closeModel(m:Long) { assertEquals(101L,m); events += "closeModel" }
}

class TinyPostLoadTest {
    private fun resource(n:String): ByteArray = requireNotNull(javaClass.getResourceAsStream("/tiny-unpack-controls/"+n)).use { it.readBytes() }
    private fun exercise(mode:String) {
        val root = Files.createTempDirectory("postload").toFile()
        val scratch = File(root,"scratch").apply { mkdir() }
        val neighbor = File(scratch,"tinyasr-job-neighbor").apply { mkdir() }
        val other = File(neighbor,"marker").apply { writeText("busy") }
        val model = File(root,"ja.tzf.gz").apply { writeBytes(resource(name)) }
        val vad = File(root,"silero_vad.onnx.gz").apply { writeBytes(resource(name)) }
        val samples = 32017
        val b=ByteBuffer.allocate(44+2*samples).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(v:String) { b.put(v.toByteArray(Charsets.US_ASCII)) }
        tag("RIFF"); b.putInt(36+2*samples); tag("WAVE"); tag("fmt "); b.putInt(16)
        b.putShort(1); b.putShort(1); b.putInt(16000); b.putInt(32000); b.putShort(2); b.putShort(16)
        tag("data"); b.putInt(2*samples); repeat(samples) { b.putShort((it*97-11000).toShort()) }
        val wav=File(root,"recovery.wav").apply { writeBytes(b.array()) }
        val job=Job()
        val phases=mutableListOf<String>()
        var callbacks=0
        PostLoadScript.reset(mode)
        val future = FutureTask<List<Cue>> {
            StudioTinyAsr.transcribe(wav,model,vad,scratch,{job.ensureActive()},{stage,_-> phases += stage},{callbacks++})
        }
        val worker=Thread(future).apply { isDaemon=true }
        try {
            worker.start()
            if (mode=="stopResult") {
                assertTrue("final JNI next() not entered",PostLoadScript.held.await(20,SECONDS))
                job.cancel()
                assertFalse("script should still be in native call",future.isDone)
                PostLoadScript.release.countDown()
            }
            var value: List<Cue>? = null
            val failure = try { value=future.get(25,SECONDS); null } catch(e:ExecutionException) { e.cause }
            val body=listOf("open","newFile","push:32000","next","push:17","next","finish")
            val close=listOf("closeFile","closeModel")
            val expected=when(mode) {
                "openFail" -> listOf("open")
                "sessionFail" -> listOf("open","newFile","closeModel")
                "finishFail" -> body+close
                else -> body+"next"+close
            }
            assertEquals(expected,PostLoadScript.events)
            when(mode) {
                "empty" -> { assertNull(failure); assertEquals(emptyList<Cue>(),value) }
                "openFail" -> { assertTrue(failure is IllegalStateException); assertTrue(failure!!.message!!.contains("could not load")) }
                "sessionFail" -> { assertTrue(failure is IllegalStateException); assertTrue(failure!!.message!!.contains("could not start")) }
                "finishFail" -> { assertTrue(failure is IOException); assertEquals("scripted finalization error",failure!!.message) }
                "badResult" -> assertTrue("expected invalid UTF-8; got "+failure, failure is MalformedInputException)
                "stopResult" -> assertTrue("cancellation must win over invalid bytes; got "+failure, failure is CancellationException)
            }
            assertEquals(mode=="empty",phases.contains("TinyASR Japanese ready"))
            if(mode!="empty") assertNull(value)
            assertEquals(if (mode=="openFail" || mode=="sessionFail") 0 else samples,PostLoadScript.count)
            assertEquals(0,callbacks)
            assertEquals(listOf(neighbor),scratch.listFiles()!!.toList()); assertEquals("busy",other.readText())
            assertArrayEquals(b.array(),wav.readBytes())
            for(f in listOf(model,vad)) assertArrayEquals(resource(f.name),f.readBytes())
            println("POSTLOAD mode="+mode+" samples="+PostLoadScript.count+" trace="+PostLoadScript.events.joinToString(",")+" result="+(failure?.javaClass?.simpleName ?: "empty-success")+" callbacks="+callbacks)
        } finally {
            job.cancel(); PostLoadScript.release.countDown(); worker.join(25000)
            if (!worker.isAlive) root.deleteRecursively()
        }
    }
    @Test fun badModelHandle() = exercise("openFail")
    @Test fun badSessionHandle() = exercise("sessionFail")
    @Test fun failureInFinalization() = exercise("finishFail")
    @Test fun malformedFinalBatch() = exercise("badResult")
    @Test fun cancellationDuringFinalBatch() = exercise("stopResult")
    @Test fun completeWithoutWords() = exercise("empty")
}
