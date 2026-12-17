package com.studiosubtitle

import android.app.Application
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StudioCleanExportAppTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app get() = instrumentation.targetContext.applicationContext as Application
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)
    private fun await(vm: StudioViewModel) = runBlocking {
        withTimeout(30_000) { withContext(Dispatchers.Main) { vm.awaitCleanExportQaIdle() } }
    }

    @Test fun separateCleanedExportKeepsSavedTracks() = fixture(false)
    @Test fun emptyCleanupDoesNotPublish() = fixture(true)

    private fun fixture(empty: Boolean) {
        val id = UUID.randomUUID().toString()
        val p = StudioProject(id, "", "Neutral subtitle test", 0, StudioMode.AUDIO, id, 1L)
        val store = StudioStore(app)
        val raw = if (empty) listOf(Cue(1000, 2500, "…")) else listOf(
            Cue(1000, 2500, "今日は雨です。"), Cue(2500, 2900, "…"), Cue(4000, 6000, "明日は晴れるかな。"))
        val edited = listOf(Cue(1100, 2400, "編集済みの字幕です。"))
        val translated = StudioEnglishTrack("old", "fixture", 0, listOf(Cue(1100, 2400, "Edited caption.")))
        store.save(p)
        store.saveCues(id, edited)
        store.saveEnglish(id, translated)
        store.saveRawJapanese(id, raw)
        val input = store.rawJapaneseSrt(id)!!
        val bytes = input.readBytes()
        val vm = StudioViewModel(app)
        val dest = File(app.cacheDir, "$id.clean.ja.srt")
        try {
            main { vm.open(p) }; await(vm)
            assertTrue(vm.state.value.hasRawJapanese)
            main { vm.prepareClassicCleanup() }; await(vm)
            var clean: StudioEditorExport? = null
            main { clean = vm.takeClassicCleanup(id) }
            if (empty) {
                assertNull(clean)
                assertTrue(vm.state.value.error?.startsWith("No cues remained") == true)
                assertFalse(dest.exists())
            } else {
                assertNotNull(clean)
                main { vm.prepareEditorExport(clean!!); vm.saveEditorExport(Uri.fromFile(dest)) }; await(vm)
                assertEquals("SRT exported.", vm.state.value.info)
                assertEquals(listOf(raw[0], raw[2]), dest.inputStream().use { StudioSrtImport.parse(it) })
                var again: StudioEditorExport? = null
                main { again = vm.takeClassicCleanup(id) }
                assertNull(again)
            }
            assertArrayEquals(bytes, input.readBytes())
            assertEquals(edited, store.loadCues(id))
            assertEquals(translated, store.loadEnglish(id))
            val reopened = StudioViewModel(app)
            main { reopened.open(p) }; await(reopened)
            assertEquals(edited, reopened.state.value.cues)
            assertTrue(reopened.state.value.hasRawJapanese)
            assertEquals(translated, reopened.state.value.englishTrack)
        } finally { dest.delete() }
    }
}
