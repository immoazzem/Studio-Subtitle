package com.studiosubtitle

import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real pinned Japanese inference through the normal saved-project and ViewModel.start route.
 * The external fixture copies are inputs only; this test never creates subtitle output itself. */
@RunWith(AndroidJUnit4::class)
class TinyAsrJapaneseJourneyTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private fun ui(block: () -> Unit) = ins.runOnMainSync { block() }

    private fun await(label: String, timeoutMs: Long = 120_000, condition: () -> Boolean) {
        val start = SystemClock.elapsedRealtime()
        while (!condition()) {
            assertTrue("Timed out: $label; current state: ${app.studio.state.value.stage}; error: ${app.studio.state.value.error}",
                SystemClock.elapsedRealtime() - start < timeoutMs)
            SystemClock.sleep(50)
        }
    }

    /** running=false is published before the previous worker's final refresh exits.
     * Prove a fresh normal user start was admitted, not merely that the UI was idle. */
    private fun beginUserJob(label: String) {
        val vm = app.studio
        val previous = vm.state.value.jobStartedMs
        var attempts = 0
        await("normal user start admitted: " + label, 20_000) {
            if (vm.state.value.jobStartedMs == previous) {
                ui {
                    // A second tap is permitted only while no fresh job was admitted.
                    if (vm.state.value.jobStartedMs == previous && !vm.state.value.running) {
                        attempts++
                        vm.start()
                    }
                }
            }
            vm.state.value.jobStartedMs != previous
        }
        println("TINYASR_FRESH_JOB_ADMITTED label=$label attempts=$attempts old=$previous new=${vm.state.value.jobStartedMs}")
    }

    @Test fun realJapaneseSpeechThroughSavedProjectAndExport() {
        assertEquals(35, Build.VERSION.SDK_INT)
        assertTrue(Build.SUPPORTED_ABIS.contains("x86_64"))
        val vm = app.studio
        val store = StudioStore(app)
        val preset = StudioPreset.TinyAsrJapanese
        val fixtures = File(app.filesDir, "tinyasr-qa")
        // No alternate engine models or forged subtitle inputs.
        preset.required.forEach {
            val source = File(fixtures, it.name)
            assertTrue("Required fixture missing: ${it.name}", source.isFile)
            source.inputStream().use { input ->
                VerifiedModelCopy.verify(input, it.bytes, it.sha)
            }
            val dest = File(store.models, it.name)
            assertFalse("Expected fresh test installation", dest.exists())
            source.copyTo(dest)
        }
        val project = StudioProject(UUID.randomUUID().toString(), "", "TinyASR original speech",
            0, StudioMode.AUDIO, "tinyasr-generated-neutral-ja", System.currentTimeMillis())
        assertFalse(store.hasCues(project.id))
        val audio = store.audioFile(project)
        File(fixtures, "canonical.wav").copyTo(audio)
        val samples = StudioMedia.wavSampleCount(audio)
        val before = audio.readBytes()
        store.save(project)
        ui { vm.setSecondPreset(null); vm.setPreset(preset); vm.open(project) }
        await("selected Japanese engine, recovered normalized audio") {
            val s = vm.state.value
            !s.running && s.modelsReady && s.active?.id == project.id && s.hasAudio && s.preset == preset
        }
        beginUserJob("speech")
        await("native Japanese job completion", 300_000) {
            !vm.state.value.running
        }
        val state = vm.state.value
        val trace = state.jobTrace.map { it.label }
        println("TINYASR_APP_TRACE stage=${state.stage} info=${state.info} error=${state.error} cues=${state.cues.size} trace=$trace")
        assertNull("TinyASR job failed: ${state.error}", state.error)
        assertTrue("Actual native route did not finish: $trace", "TinyASR Japanese ready" in trace && "Saving subtitles" in trace)
        assertEquals(preset, state.preset)
        assertTrue("No real recognized cues", state.cues.isNotEmpty())
        assertTrue(state.savedCues)
        assertTrue(state.hasRawJapanese)
        val saved = store.loadCues(project.id)
        assertEquals(state.cues, saved)
        assertArrayEquals(before, audio.readBytes())
        assertTrue(saved.all {
            it.startMs >= 0 && it.endMs > it.startMs &&
                it.endMs <= (samples + 15) / 16 && it.text.isNotBlank()
        })
        assertTrue(saved.zipWithNext().all { (a, b) -> a.startMs <= b.startMs })
        val text = saved.joinToString("") { it.text.replace(Regex("\\s"), "") }
        assertTrue("Non-Japanese recognition: $text", text.any {
            it in '\u3040'..'\u30ff' || it in '\u3400'..'\u9fff'
        })
        // A silence/placeholder engine or wrong-language decoder cannot satisfy this check.
        assertTrue("Expected neutral spoken vocabulary, got: $text",
            listOf("今日", "天気", "明日", "図書館", "としょかん", "てんき").count { it in text } >= 2)
        val raw = requireNotNull(store.rawJapaneseSrt(project.id)).readText()
        assertTrue(raw.contains("-->"))
        assertTrue(raw.contains("今日") || raw.contains("天気") || raw.contains("図書館") || raw.contains("明日"))
        assertTrue(Subtitle.srt(saved).contains("-->"))
        // Preserve a successful user's subtitle track if an installed cache is corrupted
        // without changing its size. Only the QA-owned fixture model is altered.
        val model = File(store.models, preset.model.name)
        val modelSize = model.length()
        val originalLast = java.io.RandomAccessFile(model, "rw").use {
            it.seek(modelSize - 1)
            val last = it.readUnsignedByte()
            it.seek(modelSize - 1)
            it.writeByte(last xor 1)
            last
        }
        try {
            assertEquals(modelSize, model.length())
            beginUserJob("corrupt")
            await("corrupt model rejection", 120_000) { !vm.state.value.running }
            val failureState = vm.state.value
            println("TINYASR_CORRUPTION_TRACE error=${failureState.error} trace=${failureState.jobTrace.map { it.label }}")
            assertTrue("A same-size corrupt model must fail exact verification: ${failureState.error}",
                failureState.error.orEmpty().contains("TinyASR model verification failed"))
            assertEquals(saved, store.loadCues(project.id))
            assertEquals(raw, requireNotNull(store.rawJapaneseSrt(project.id)).readText())
            assertArrayEquals(before, audio.readBytes())
        } finally {
            java.io.RandomAccessFile(model, "rw").use {
                it.seek(modelSize - 1)
                it.writeByte(originalLast)
            }
        }
        println("TINYASR_JAPANESE_REAL_JOB_PASS cues=${saved.size} samples=$samples text=$text")
    }
}
