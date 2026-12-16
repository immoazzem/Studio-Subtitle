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
class StudioClassicLongProductTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun awaitComplete(vm: StudioViewModel) = kotlinx.coroutines.runBlocking {
        kotlinx.coroutines.withTimeout(240_000) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { vm.awaitClassicProductQaIdle() }
        }
    }
    @Test fun actualProductSavesMeasuredJapaneseAndReloads() = fixture(false)
    @Test fun actualProductCancelBeforeSave() = fixture(true)

    private fun fixture(cancel: Boolean) {
        assertEquals("com.studiosubtitle", instrumentation.targetContext.packageName)
        assertEquals("com.studiosubtitle.test", instrumentation.context.packageName)
        val id = UUID.randomUUID().toString()
        val project = StudioProject(id, "", "Classic long transaction fixture", 0, StudioMode.AUDIO, id, 1L)
        val store = StudioStore(app)
        val wav = store.audioFile(project)
        val samples = 1_488_000
        val out = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
        out.putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(samples * 2)
        val root = java.io.File(app.cacheDir, "classic-long-qa-$id")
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
        var ownsModels = false
        try {
            run {
                val assets = instrumentation.context.assets
                val hashes = assets.open("classic-long-qa/payload.sha256").bufferedReader().useLines { lines ->
                    lines.associate { it.substringAfter("  ") to it.substringBefore("  ") }
                }
                val paths = listOf("neutral-ja.f32", "silero.onnx", "model/model.bin", "model/config.json", "model/tokenizer.json", "model/vocabulary.txt")
                assertEquals(paths.toSet(), hashes.keys)
                for (path in paths) {
                    val target = java.io.File(root, path)
                    target.parentFile?.mkdirs()
                    val digest = java.security.MessageDigest.getInstance("SHA-256")
                    assets.open("classic-long-qa/$path", android.content.res.AssetManager.ACCESS_STREAMING).use { input ->
                        target.outputStream().use { output ->
                            java.security.DigestInputStream(input, digest).copyTo(output)
                        }
                    }
                    assertEquals("instrumentation payload $path", hashes.getValue(path),
                        digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
                }
            }
            assertTrue(StudioClassicCt2.available)
            val model = java.io.File(app.filesDir, "classic-preview-models/${StudioClassicCt2Model.directoryName}")
            val silero = java.io.File(app.filesDir, "classic-silero-models/ed9a06cd89a93e47838f564998a6c09b655d7f43/silero_vad_v6.onnx")
            check(!model.exists() && !silero.exists())
            ownsModels = true
            check(model.parentFile!!.mkdirs() || model.parentFile!!.isDirectory)
            check(silero.parentFile!!.mkdirs() || silero.parentFile!!.isDirectory)
            java.io.File(root, "model").copyRecursively(model)
            java.io.File(root, "silero.onnx").copyTo(silero)
            store.save(project)
            wav.outputStream().use { f ->
                f.write(out.array())
                run {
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
            awaitComplete(vm)
            assertEquals("exact project opened", id, vm.state.value.active?.id)
            main { vm.startClassicPreview() }
            awaitComplete(vm)
            assertTrue("Short preview still rejects a 93 s input", vm.state.value.error.orEmpty().contains("30 seconds or less"))
            assertFalse(store.hasCues(id))
            val beforeSave = java.util.concurrent.atomic.AtomicReference<List<Cue>>()
            main {
                vm.classicProductQaBeforeSave = { cues ->
                    beforeSave.set(cues.toList())
                    if (cancel) main { vm.cancel() }
                }
                vm.startClassicLongPreview()
            }
            awaitComplete(vm)
            assertFalse(vm.state.value.running)
            assertNull(vm.state.value.error)
            val recognized = checkNotNull(beforeSave.get()) { "Product recognition never reached the commit gate" }
            assertEquals(expected, recognized.map { it.startMs to it.endMs })
            assertTrue(recognized.any { cue -> cue.text.any { it in '\u3040'..'\u30ff' || it in '\u4e00'..'\u9fff' } })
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
                awaitComplete(next)
                assertEquals("fresh owner reopened exact project", id, next.state.value.active?.id)
                assertEquals(recognized, next.state.value.cues)
            }
            assertTrue(wav.isFile)
        } finally {
            if (ownsModels) java.io.File(app.filesDir, "classic-preview-models/${StudioClassicCt2Model.directoryName}").deleteRecursively()
            if (ownsModels) java.io.File(app.filesDir, "classic-silero-models/ed9a06cd89a93e47838f564998a6c09b655d7f43").deleteRecursively()
            root.deleteRecursively()
            wav.delete()
            val projects = java.io.File(app.filesDir, "studio/projects")
            listOf("$id.json", "$id.cues").forEach { android.util.AtomicFile(java.io.File(projects, it)).delete() }
        }
    }
}
