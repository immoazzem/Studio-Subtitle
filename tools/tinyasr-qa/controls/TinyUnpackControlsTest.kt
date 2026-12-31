package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import org.junit.Assert.*
import org.junit.Test

class TinyUnpackControlsTest {
    private class ReachedLoaderBoundary : RuntimeException()
    private fun resource(name: String): ByteArray =
        requireNotNull(javaClass.getResourceAsStream("/tiny-unpack-controls/" + name)).use { it.readBytes() }

    private fun exercise(target: String, stop: Boolean) {
        val root = Files.createTempDirectory("tiny-unpack-control").toFile()
        val installed = File(root, "installed").apply { mkdir() }
        val scratch = File(root, "scratch").apply { mkdir() }
        val names = listOf("ja.tzf","silero_vad.onnx")
        val packed = names.associateWith { resource(it+".gz") }
        val raw = names.associateWith { resource(it) }
        for (name in names) File(installed,name+".gz").writeBytes(packed.getValue(name))
        val wavBytes = resource("recovery.wav")
        val wav = File(root, "recovery.wav").apply { writeBytes(wavBytes) }
        val neighbor = File(scratch, "tinyasr-job-neighbor").apply { mkdir() }
        val marker = File(neighbor, "marker").apply { writeText("in use") }

        fun jobDir() = scratch.listFiles().orEmpty().single { it.isDirectory && it != neighbor }
        val held = CountDownLatch(1)
        val release = CountDownLatch(1)
        val paused = CountDownLatch(1)
        val partial = AtomicLong(0)
        val seenLoad = AtomicBoolean(false)
        val phases = Collections.synchronizedList(mutableListOf<StudioJobControl>())
        val gate = StudioPauseGate { p -> phases.add(p); if (p == StudioJobControl.PAUSED) paused.countDown() }
        val job = Job()
        val size = raw.getValue(target).size.toLong()
        fun bytesStillIntact() {
            assertArrayEquals(wavBytes,wav.readBytes())
            for (name in names) assertArrayEquals(packed.getValue(name),File(installed,name+".gz").readBytes())
            assertEquals("in use",marker.readText())
        }
        val work = FutureTask<String> {
            try {
                StudioTinyAsr.transcribe(wav,File(installed,"ja.tzf.gz"),File(installed,"silero_vad.onnx.gz"),scratch,{
                    val current = scratch.listFiles().orEmpty().singleOrNull { it != neighbor && it.isDirectory }
                    val count = current?.let { File(it,target).length() } ?: 0L
                    if (count in 1 until size && partial.compareAndSet(0L, count)) {
                        held.countDown()
                        check(release.await(15, SECONDS))
                    }
                    gate.checkpoint { job.ensureActive() }
                },{ stage, _ ->
                    if (stage == "Loading TinyASR Japanese") {
                        seenLoad.set(true)
                        for (name in names) assertArrayEquals(raw.getValue(name), File(jobDir(),name).readBytes())
                        throw ReachedLoaderBoundary()
                    }
                },{ error("No cues permitted during verification") })
                error("Unexpected transcribe return")
            } catch (_: ReachedLoaderBoundary) { "verified-to-loader" }
              catch (_: CancellationException) { "cancelled" }
              finally { gate.finish() }
        }
        val worker = Thread(work).apply { isDaemon = true }
        try {
            gate.begin(true)
            worker.start()
            assertTrue("did not see actual partial raw output: "+target, held.await(15, SECONDS))
            gate.toggle()
            release.countDown()
            assertTrue("no PAUSED acknowledgement", paused.await(15, SECONDS))
            assertFalse(work.isDone)
            assertEquals(partial.get(), File(jobDir(),target).length())
            assertTrue(partial.get() in 1 until size)
            if (target == names[1]) assertArrayEquals(raw.getValue(names[0]),File(jobDir(),names[0]).readBytes())
            else assertFalse(File(jobDir(),names[1]).exists())
            bytesStillIntact()
            if (stop) gate.stop { job.cancel() } else gate.toggle()
            assertEquals(if (stop) "cancelled" else "verified-to-loader", work.get(15,SECONDS))
            assertEquals(!stop, seenLoad.get())
            assertEquals(listOf(StudioJobControl.RUNNING,StudioJobControl.PAUSING,StudioJobControl.PAUSED,
                if (stop) StudioJobControl.STOPPING else StudioJobControl.RUNNING, StudioJobControl.UNAVAILABLE), phases.toList())
            assertEquals(listOf(neighbor),scratch.listFiles().orEmpty().toList())
            bytesStillIntact()
            println("UNPACK_WITNESS target=$target pauseBytes="+partial.get()+" total="+size+" stop="+stop+" verifiedToLoader="+seenLoad.get())
        } finally {
            release.countDown()
            if (!work.isDone) gate.stop { job.cancel() }
            worker.join(16000)
            if (!worker.isAlive) root.deleteRecursively()
        }
    }
    @Test fun pauseModelAndStop() = exercise("ja.tzf", true)
    @Test fun pauseModelAndResume() = exercise("ja.tzf", false)
    @Test fun pauseVadAndStop() = exercise("silero_vad.onnx", true)
    @Test fun pauseVadAndResume() = exercise("silero_vad.onnx", false)
}
