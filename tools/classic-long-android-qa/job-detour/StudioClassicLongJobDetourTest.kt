package com.studiosubtitle

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudioClassicLongJobDetourTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun waitFor(description: String, predicate: () -> Boolean) {
        val deadline = System.nanoTime() + 240_000_000_000L
        while (!predicate() && System.nanoTime() < deadline) Thread.sleep(30)
        assertTrue(description, predicate())
    }
    @Test fun atomicSaveAndReopenPreserveExactJapaneseAndAbsoluteTimes() = fixture(false, false)
    @Test fun cancelImmediatelyBeforeCommitLeavesNoCueFiles() = fixture(true, false)

    @Test fun actualEnginesSaveMeasuredJapaneseAndReload() = fixture(false, true)
    @Test fun actualEnginesCancelBeforeSave() = fixture(true, true)

    private fun fixture(cancel: Boolean, real: Boolean) {
        val id = UUID.randomUUID().toString()
        val project = StudioProject(id, "", "Classic long transaction fixture", 0, StudioMode.AUDIO, id, 1L)
        val store = StudioStore(app)
        val wav = store.audioFile(project)
        val samples = 1_488_000
        val out = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
        out.putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(samples * 2)
        val cueList = listOf(Cue(2748, 6748, "日本語です。"), Cue(86548, 90108, "おう"))
        val root = java.io.File(app.filesDir, "classic-long-qa")
        val expected = listOf(
            2748L to 6748L,
            6748L to 13856L,
            13856L to 17356L,
            17356L to 25956L,
            25956L to 29956L,
            29956L to 32956L,
            32956L to 40564L,
            40564L to 49196L,
            49196L to 52196L,
            52196L to 55196L,
            55196L to 59836L,
            59836L to 61836L,
            61836L to 62836L,
            62836L to 66836L,
            66836L to 72468L,
            72468L to 75468L,
            75468L to 78968L,
            78968L to 86548L,
            86548L to 90108L
        )
        val actual = java.util.concurrent.atomic.AtomicReference<List<Cue>>()
        try {
            store.save(project)
            wav.outputStream().use { f ->
                f.write(out.array())
                val zeros = ByteArray(16000)
                if (!real) {
                    repeat(samples * 2 / zeros.size) { f.write(zeros) }
                    f.write(zeros, 0, samples * 2 % zeros.size)
                } else {
                    val bytes = java.io.File(root,"neutral-ja.f32").readBytes()
                    assertEquals(576_000, bytes.size)
                    assertEquals("826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd",
                        java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) })
                    val decoded = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                    val quant = ByteBuffer.allocate(288_000).order(ByteOrder.LITTLE_ENDIAN)
                    while (decoded.hasRemaining()) quant.putShort(Math.rint(decoded.get().toDouble() * 32768).toInt().toShort())
                    f.write(ByteArray(32_000))
                    repeat(8) { i -> f.write(quant.array()); f.write(ByteArray(32_000 * (2+i%2))) }
                }
            }
            val vm = StudioViewModel(app)
            main { vm.open(project) }
            waitFor("exact project opened") { vm.state.value.active?.id == id && !vm.state.value.running }
            main {
                vm.startClassicLongTrial({ source, count, checkpoint ->
                    checkpoint()
                    assertEquals(wav.canonicalFile, source.canonicalFile)
                    assertEquals(samples.toLong(), count)
                    val recognized = if (real) ClassicLongJobCoordinator.recognize(root, source, count, checkpoint) else cueList
                    actual.set(recognized)
                    recognized
                }, beforeCommit = { if (cancel) main { vm.cancel() } })
            }
            waitFor("long trial finished") { !vm.state.value.running }
            assertNull(vm.state.value.error)
            val recognized = checkNotNull(actual.get()) { "No recognizer result reached the commit gate" }
            if (real) {
                assertEquals(expected, recognized.map { it.startMs to it.endMs })
                assertTrue(recognized.any { cue -> cue.text.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' } })
            }
            val reopened = StudioStore(app)
            if (cancel) {
                assertFalse(reopened.hasCues(id))
                assertFalse(vm.state.value.savedCues)
                assertTrue(vm.state.value.info.orEmpty().startsWith("Cancelled"))
            } else {
                assertTrue(vm.state.value.savedCues)
                assertEquals(recognized, reopened.loadCues(id))
                val next = StudioViewModel(app)
                main { next.open(reopened.projects().single { it.id == id }) }
                waitFor("new job owner reopens saved cues") { next.state.value.active?.id == id && !next.state.value.running }
                assertEquals(recognized, next.state.value.cues)
            }
            assertTrue(wav.isFile)
        } finally {
            wav.delete()
            val projects = java.io.File(app.filesDir, "studio/projects")
            listOf("$id.json", "$id.cues").forEach { android.util.AtomicFile(java.io.File(projects, it)).delete() }
        }
    }
}
