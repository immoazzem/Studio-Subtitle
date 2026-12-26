package com.studiosubtitle

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in only. Uses MainActivity's ordinary StudioApplication.studio, not a provider override.
 * The sole external input is the production-pinned Tencent GGUF, staged outside the APK. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RealHyMtOfflineJourneyTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()
    private val filename = "HyMT-neutral.srt"
    private val originalRows = listOf(
        Cue(2501L, 4007L, "青い傘を持ってきてください。", "0009"),
        Cue(1027L, 3113L, "電車は九時に出発します。", "2"),
        Cue(4301L, 5299L, "Platform 4", "007")
    )
    private val canonical = "Hy-MT2-1.8B-Q4_K_M.gguf"
    private fun gate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("realHyMt") == "pinned-offline")
        assertEquals(canonical, StudioTranslationModel.file.name)
        assertEquals(1_133_080_448L, StudioTranslationModel.file.bytes)
        assertEquals("dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699", StudioTranslationModel.file.sha)
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
    }
    private fun recent(): StudioProject {
        ui.waitUntil(25_000) { vm.state.value.projects.size == 1 && !vm.state.value.running }
        ui.onNodeWithContentDescription("Open latest project").assertIsEnabled().performClick()
        ui.waitUntil(25_000) { vm.state.value.active?.title == filename && !vm.state.value.running }
        return requireNotNull(vm.state.value.active)
    }
    private fun verifySource(p: StudioProject) {
        assertEquals(filename, p.title)
        assertTrue(p.mode.subtitleOnly && p.uri.isEmpty())
        assertEquals(originalRows, store.loadCues(p.id))
        assertArrayEquals(File(app.cacheDir, "hymt-qa-original.srt").readBytes(), store.rawJapaneseSrt(p.id)!!.readBytes())
        assertFalse(store.audioFile(p).exists())
    }
    private fun verifyEnglish(p: StudioProject): StudioEnglishTrack {
        verifySource(p)
        val en = requireNotNull(store.loadEnglish(p.id))
        assertTrue(en.matches(originalRows))
        assertEquals(canonical, en.model)
        assertEquals(originalRows.map { Triple(it.sourceId,it.startMs,it.endMs) }, en.cues.map { Triple(it.sourceId,it.startMs,it.endMs) })
        val lines = en.cues.map { it.text }
        // Log actual model text for these fixed public fixtures, before any meaning checks.
        en.cues.forEach { Log.i("StudioRealHyMT", "OUTPUT id=" + it.sourceId + " ms=" + it.startMs + ".." + it.endMs + " text=" + it.text) }
        val line1 = lines[0].lowercase()
        val line2 = lines[1].lowercase()
        assertTrue("Lost blue umbrella: " + lines[0], "blue" in line1 && "umbrella" in line1)
        assertTrue("Lost train at nine: " + lines[1], "train" in line2 && ("nine" in line2 || "9" in line2))
        assertNotEquals(originalRows[0].text, lines[0])
        assertNotEquals(originalRows[1].text, lines[1])
        assertEquals("Untranslated non-Japanese cue must be verbatim", originalRows[2].text, lines[2])
        return en
    }
    @Test fun realPickerImportAndDeclineMissingWeights() {
        gate()
        assertTrue(store.projects().isEmpty())
        assertFalse(File(store.models,canonical).exists())
        assertFalse(File(store.legacyModels,canonical).exists())
        ActivityScenario.launch(MainActivity::class.java).use {
            realPickers {
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Import SRT"))
                ui.onNodeWithText("Import SRT").assertIsEnabled().performClick()
                tapPicker { it == filename || it == "HyMT-neutral" }
                ui.waitUntil(25_000) { vm.state.value.active != null && !vm.state.value.running || vm.state.value.error != null }
            }
            assertNull(vm.state.value.error,vm.state.value.error)
            val p = requireNotNull(vm.state.value.active)
            verifySource(p); assertNull(store.loadEnglish(p.id))
            ui.onNodeWithText("Translate to English").assertIsEnabled().performScrollTo().performClick()
            ui.onNodeWithText("Download the offline translator?").assertExists()
            ui.onNodeWithText("Not now").performClick()
            verifySource(p); assertNull(store.loadEnglish(p.id))
            assertFalse(vm.state.value.downloading)
            Log.i("StudioRealHyMT","PASS real Files picker, saved source identity, no weights, explicit download declined.")
        }
    }
    private fun restoreFromFiles(genuine: Boolean) {
        gate()
        val dst = File(store.models, canonical)
        assertFalse(dst.exists())
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Pipeline").performClick()
            ui.onNodeWithText("Model backups").assertIsEnabled().performScrollTo().performClick()
            realPickers {
                ui.onNodeWithText("Restore model files").assertIsEnabled().performScrollTo().performClick()
                tapPicker { it == "HyMT-backup.gguf" || it == "HyMT-backup" }
            }
            ui.waitUntil(240_000L) {
                val state = vm.state.value
                !state.running && (state.error != null || state.info == "1 verified model restored.")
            }
            if (genuine) {
                assertNull(vm.state.value.error,vm.state.value.error)
                assertEquals("1 verified model restored.",vm.state.value.info)
                assertEquals(StudioTranslationModel.file.bytes,dst.length())
                Log.i("StudioRealHyMT","PASS actual pinned backup restored from Android Files to the ordinary current model folder.")
            } else {
                assertTrue(vm.state.value.error,vm.state.value.error.orEmpty().contains("does not match a supported model size or name"))
                assertFalse(dst.exists())
                Log.i("StudioRealHyMT","PASS real backup picker rejected an unsupported-size probe before any weight download.")
            }
        }
    }
    @Test fun rejectWrongSizedBackupThroughTheActualRestorePicker() = restoreFromFiles(false)
    @Test fun restoreGenuineWeightsThroughTheActualRestorePicker() = restoreFromFiles(true)
    @Test fun translateWithOfficialWeightsAndSaveGeneratedEnglish() {
        gate()
        val model = File(store.models, canonical)
        assertEquals(StudioTranslationModel.file.bytes, model.length())
        ActivityScenario.launch(MainActivity::class.java).use {
            val p = recent()
            verifySource(p); assertNull(store.loadEnglish(p.id))
            val start = SystemClock.elapsedRealtime()
            ui.onNodeWithText("Translate to English").assertIsEnabled().performScrollTo().performClick()
            ui.waitUntil(480_000L) {
                !vm.state.value.running && (vm.state.value.englishTrack != null || vm.state.value.error != null)
            }
            val elapsed = SystemClock.elapsedRealtime() - start
            assertNull(vm.state.value.error, vm.state.value.error)
            assertEquals(StudioInstalledTranslation.State.VERIFIED, StudioInstalledTranslation.state(model))
            val en = verifyEnglish(p)
            assertEquals(en, vm.state.value.englishTrack)
            assertFalse(vm.state.value.englishStale)
            ui.onNodeWithText("Save English SRT").assertIsEnabled()
            val hwm = File("/proc/self/status").useLines { lines -> lines.firstOrNull { it.startsWith("VmHWM:") } }
            Log.i("StudioRealHyMT","PASS official verified-FD decode; two generated lines, one unchanged, exact IDs/times; tap-to-saved-ms=" + elapsed +
                "; process lifetime " + hwm + "; Java heap limit bytes=" + Runtime.getRuntime().maxMemory())
        }
    }
    @Test fun forceStoppedAppReopensShowsAndExportsExactGeneratedTrack() {
        gate()
        ActivityScenario.launch(MainActivity::class.java).use {
            val p = recent()
            val en = verifyEnglish(p)
            assertEquals(en,vm.state.value.englishTrack)
            ui.onNodeWithText("View English").performScrollTo().performClick()
            ui.onNodeWithText("English track").assertExists()
            ui.onNodeWithText(en.cues.first().text).assertExists()
            // Use the same export callback as the Save English SRT document result, pointing at
            // an app-private QA destination. We don't claim a CREATE_DOCUMENT picker test here.
            val dst = File(app.cacheDir,"hymt-qa-export.en.srt")
            inst.runOnMainSync { vm.exportEnglish(Uri.fromFile(dst)) }
            ui.waitUntil(25_000) { !vm.state.value.running && (dst.length() > 0 || vm.state.value.error != null) }
            assertNull(vm.state.value.error,vm.state.value.error)
            assertEquals(en.cues,StudioSrtImport.parseProject(dst.readBytes()))
            verifySource(p)
            Log.i("StudioRealHyMT","PASS true force-stop/cold reopen, visible generated text and complete saved English SRT kept all identifiers, times and order.")
        }
    }
}
