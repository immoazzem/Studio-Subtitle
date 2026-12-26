package com.studiosubtitle

import android.app.Instrumentation
import android.content.Intent
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises ordinary StudioApplication, actual SAF, media extraction and production CrispASR.
 * No transcript is supplied to the recognizer, no prewritten project/cues, no model substitution. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class RealKotobaOfflineJourneyTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()
    private val speech get() = StudioPreset.KotobaQ5.model
    private val vad get() = StudioModels.vad
    private val tag = "StudioRealKotoba"
    private val wav = "Gap-year.wav"
    private fun gate() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("realKotoba") == "pinned-offline")
        assertEquals("x86_64", android.os.Build.SUPPORTED_ABIS.first())
        assertEquals(537819875L, speech.bytes); assertEquals("4a3b92192b5d3578ff854a5876213e2e27af0c2d357492c2d14271e82c303658",speech.sha)
        assertEquals(2357952L,vad.bytes); assertEquals("72d37db1a5d2a9db386d1452b3f54d13f97bea79710105fc65acd050ea7db600",vad.sha)
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
    }
    @Test fun selectKotobaAndImportTheLicensedSpeechThroughFiles() {
        gate(); assertTrue(store.projects().isEmpty())
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Pipeline").performClick()
            ui.onNodeWithText("Compact Japanese-focused option for dialogue.").performScrollTo().performClick()
            ui.waitUntil(20_000) { vm.state.value.preset == StudioPreset.KotobaQ5 }
            ui.onNodeWithText("Done").performClick()
            realPickers {
                ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Import audio"))
                ui.onNodeWithText("Import audio").performClick()
                tapPicker { name -> name == wav || name == "Gap-year" }
                ui.waitUntil(25_000) { vm.state.value.pick != null && !vm.state.value.running || vm.state.value.error != null }
            }
            assertNull(vm.state.value.error,vm.state.value.error)
            val track = requireNotNull(vm.state.value.pick).tracks.single()
            ui.onNodeWithText("Choose an audio track").assertExists()
            ui.onNodeWithText(track.label).assertIsEnabled().performClick()
            ui.waitUntil(25_000) { vm.state.value.active?.title == wav && !vm.state.value.running }
            val p = requireNotNull(vm.state.value.active)
            assertEquals(StudioMode.AUDIO,p.mode); assertEquals(0,p.track); assertTrue(p.uri.startsWith("content:"))
            assertFalse(vm.state.value.hasRawJapanese); assertFalse(vm.state.value.savedCues)
            assertFalse(vm.state.value.modelsReady); assertFalse(vm.state.value.downloading)
            assertFalse(File(store.models,speech.name).exists())
            Log.i(tag,"PASS ordinary Kotoba Q5 preset, Android Files audio pick, actual audio track; no weights, no saved tracks.")
        }
    }
    private fun restore(which: String, pin: StudioModels.Model?) {
        gate()
        if (pin != null) assertFalse(File(store.models,pin.name).exists())
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Pipeline").performClick()
            ui.onNodeWithText("Model backups").performScrollTo().performClick()
            realPickers {
                ui.onNodeWithText("Restore model files").assertIsEnabled().performScrollTo().performClick()
                tapPicker { it == which || it == which.substringBeforeLast('.') }
            }
            ui.waitUntil(180_000L) { val s=vm.state.value; !s.running && (s.error != null || s.info == "1 verified model restored.") }
            if (pin == null) {
                assertTrue(vm.state.value.error,vm.state.value.error.orEmpty().contains("does not match a supported model size or name"))
                assertFalse(File(store.models,speech.name).exists()); assertFalse(File(store.models,vad.name).exists())
                Log.i(tag,"PASS exact backup picker rejected short non-model before transfers; no installed weights.")
            } else {
                assertNull(vm.state.value.error,vm.state.value.error)
                assertEquals("1 verified model restored.",vm.state.value.info)
                assertEquals(pin.bytes,File(store.models,pin.name).length())
                // Same-size anime and Kotoba catalog entries must never be confused.
                assertFalse(File(store.models,StudioPreset.AnimeQ5.model.name).exists())
                Log.i(tag,"PASS restored genuine "+pin.name+" into the ordinary app model directory.")
            }
        }
    }
    @Test fun rejectInvalidBackupBeforeWeightTransfer() = restore("Probe.bin",null)
    @Test fun restoreActualDetector() = restore("FireRed-backup.gguf",vad)
    @Test fun restoreActualKotoba() = restore("Kotoba-backup.bin",speech)
    private fun recent(): StudioProject {
        ui.waitUntil(25_000) { vm.state.value.projects.size == 1 && vm.state.value.modelsReady && !vm.state.value.running }
        ui.onNodeWithContentDescription("Open latest project").performClick()
        ui.waitUntil(25_000) { vm.state.value.active?.title == wav && !vm.state.value.running }
        assertEquals(StudioPreset.KotobaQ5,vm.state.value.preset)
        assertEquals(NativeSensitivity.Balanced,vm.state.value.sensitivity);assertNull(vm.state.value.secondPreset)
        return requireNotNull(vm.state.value.active)
    }
    private fun digest(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun verifyRows(label:String, rows:List<Cue>) {
        assertTrue("No real "+label+" cues",rows.isNotEmpty())
        for ((i,c) in rows.withIndex()) {
            Log.i(tag,"OUTPUT "+label+" "+(i+1)+" "+c.startMs+".."+c.endMs+" "+c.text)
            assertTrue("$label outside the known 9000ms source: $c",c.startMs >= 0 && c.endMs > c.startMs && c.endMs <= 9000L && c.text.isNotBlank())
        }
        val text=rows.joinToString("") { it.text }.filterNot { it.isWhitespace() }
        val hits=listOf("海外","大学","コース","進学","ギャップ").filter { it in text }
        Log.i(tag,"ANCHORS "+label+" "+hits.joinToString("/"))
        assertTrue("Recognized words do not support the independently identified recording topic: "+text,hits.size >= 2)
    }
    @Test fun ordinaryTranscribeRunsTheRealDetectorAndWhisper() {
        gate()
        ActivityScenario.launch(MainActivity::class.java).use {
            val p=recent()
            assertFalse(vm.state.value.savedCues);assertFalse(vm.state.value.hasRawJapanese)
            val prior=vm.state.value.jobStartedMs
            val start=SystemClock.elapsedRealtime()
            ui.onNodeWithText("Transcribe").assertIsEnabled().performScrollTo().performClick()
            ui.waitUntil(480_000) { val s=vm.state.value; s.jobStartedMs>prior && !s.running }
            val ms=SystemClock.elapsedRealtime()-start
            val state=vm.state.value
            Log.i(tag,"END ordinary worker in ms="+ms+" phases="+state.jobTrace.joinToString("|") { it.label }+" error="+state.error)
            assertNull(state.error,state.error)
            assertTrue(state.jobTrace.any { it.label.startsWith("Detecting speech") })
            assertTrue(state.jobTrace.any { it.label.startsWith("Loading Kotoba") })
            assertTrue(state.jobTrace.any { it.label.startsWith("Transcribing Japanese speech") })
            assertTrue(state.hasRawJapanese && state.savedCues)
            assertEquals(144000L,StudioMedia.wavSampleCount(store.audioFile(p)))
            val raw=requireNotNull(store.rawJapaneseSrt(p.id)).readBytes()
            val rows=store.loadCues(p.id)
            assertEquals(rows,state.cues); assertNull(store.loadEnglish(p.id))
            val hwm=File("/proc/self/status").useLines { lines -> lines.firstOrNull { it.startsWith("VmHWM:") } }
            Log.i(tag,"MEASURE tap-to-saved-ms="+ms+" lifetime "+hwm+" java-heap-limit-bytes="+Runtime.getRuntime().maxMemory())
            verifyRows("raw", StudioSrtImport.parseProject(raw))
            verifyRows("editable",rows)
            // Witnesses are derived only after saving; never input to inference. Check them in a new process.
            File(app.cacheDir,"qa-witness-raw").writeText(digest(raw))
            File(app.cacheDir,"qa-witness-edit").writeText(studioCueFingerprint(rows))
            Log.i(tag,"PASS production FireRed and Kotoba decode, genuine raw + editable Japanese saved.")
        }
    }
    /** Suggest the local QA folder, never intercept/replace a result; Android Files saves each file. */
    private fun createInFiles(button:String, success:String) {
        val monitor=object: Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action==Intent.ACTION_CREATE_DOCUMENT) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,folderUri)
                return null
            }
        }
        inst.addMonitor(monitor)
        try {
            ui.onNodeWithText(button).assertIsEnabled().performScrollTo().performClick()
            tapPicker { it.equals("Save",true) }
            ui.waitUntil(35_000) { !vm.state.value.running && (vm.state.value.info == success || vm.state.value.error != null) }
            assertNull(vm.state.value.error,vm.state.value.error)
            assertEquals(success,vm.state.value.info)
        } finally { inst.removeMonitor(monitor) }
    }
    private fun exported(name:String):ByteArray {
        // The test process uses no extra storage privilege. adb-shell's scoped view reads
        // just the known, user-selected public QA output after the unmodified app has saved it.
        val fd=inst.uiAutomation.executeShellCommand("cat /sdcard/Download/StudioProjectQa/"+name)
        return ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes() }
    }
    @Test fun coldReopenAndExportBothRealFiles() {
        gate()
        ActivityScenario.launch(MainActivity::class.java).use {
            val p=recent(); val rows=store.loadCues(p.id); val raw=requireNotNull(store.rawJapaneseSrt(p.id)).readBytes()
            assertEquals(File(app.cacheDir,"qa-witness-raw").readText(),digest(raw))
            assertEquals(File(app.cacheDir,"qa-witness-edit").readText(),studioCueFingerprint(rows))
            assertTrue(vm.state.value.savedCues && vm.state.value.hasRawJapanese)
            assertEquals(rows,vm.state.value.cues)
            ui.onNodeWithText("Export").performClick()
            createInFiles("Save Raw Japanese SRT","Raw Japanese SRT saved.")
            assertArrayEquals(raw,exported("Gap-year.raw.ja.srt"))
            createInFiles("Save file","SRT exported.")
            val editedDisk=StudioSrtImport.parseProject(exported("Gap-year.ja.srt"))
            val expected=rows.map { Triple(it.startMs,it.endMs,it.text.trim()) }
            assertEquals(expected,editedDisk.map { Triple(it.startMs,it.endMs,it.text.trim()) })
            Log.i(tag,"PASS cold reopen, byte-identical raw and every editable cue/time through both actual Android Create document pickers.")
        }
    }
}
