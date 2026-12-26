package com.studiosubtitle

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONArray
import org.json.JSONObject
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real project screens and storage; all texts below are synthetic fixtures, not model output. */
@OptIn(ExperimentalTestApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EnglishSidecarGuardTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule(effectContext = StandardTestDispatcher())
    private val project = StudioProject("qa-english-guard", "", "Paper guard.srt", -1, StudioMode.SUBTITLE_ONLY, "paper", 1L)
    private val dir get() = File(app.filesDir, "studio/projects")
    private val file get() = File(dir, project.id + ".en.cues")
    private val originalEnglish get() = File(app.cacheDir, "qa-original-english")
    private val savedJapanese get() = File(app.cacheDir, "qa-verified-japanese")
    private val damaged get() = originalEnglish.readBytes().dropLast(3).toByteArray()
    private val newer get() = english.copy(model = "Other saved fixture", cues = english.cues.map { it.copy(text = "Different paper.") })
    private fun seed() {
        assertTrue(store.projects().isEmpty())
        store.storeSubtitleImport(project, before, raw)
        store.saveCues(project.id, edited, verify = true)
        store.saveEnglish(project.id, english)
        originalEnglish.writeBytes(file.readBytes())
        savedJapanese.writeBytes(StudioMediaResultFiles(dir).current(project.id).edited.readBytes())
    }
    private fun checkJapanese() {
        assertArrayEquals(raw, store.rawJapaneseSrt(project.id)!!.readBytes())
        assertArrayEquals(savedJapanese.readBytes(), StudioMediaResultFiles(dir).current(project.id).edited.readBytes())
        assertEquals(edited, store.loadCues(project.id))
    }
    private inner class Probe : SavedTrackTranslator {
        override val modelName = "Controlled QA transcription-free provider"
        var calls = 0
        var atDecode: () -> Unit = {}
        override fun isReady(dir: File) = true
        override fun translate(model: File, source: List<Cue>, contextLines: Int, checkCancelled: () -> Unit,
            progress: (Int, Int) -> Unit): List<Cue> {
            calls++; atDecode(); checkCancelled()
            return source.mapIndexed { i, cue -> cue.copy(text = english.cues[i].text) }
        }
    }
    private fun idle(model: StudioViewModel) {
        ui.waitUntil(15_000) { !model.state.value.running }
        runBlocking { withTimeout(15_000) { model.viewModelScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() } } }
        ui.waitForIdle()
    }
    private fun open(probe: Probe = Probe(), block: (StudioViewModel, Probe) -> Unit) {
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            lateinit var model: StudioViewModel
            activity.onActivity { a ->
                model = StudioViewModel(app, probe)
                a.setContent {
                    // The Activity initially mounts its default model. Do not drive that earlier
                    // composition while the controlled translator's own screen is still mounting.
                    key(model) { Box(Modifier.fillMaxSize().testTag("guard-qa-mounted")) { StudioApp(model) } }
                }
            }
            openLatest(model); block(model, probe)
        }
    }
    private fun waitEnabled(matcher: SemanticsMatcher) {
        ui.waitUntil(15_000) { ui.onAllNodes(matcher and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
    }
    private fun openLatest(model: StudioViewModel) {
        ui.waitUntil(15_000) { model.state.value.projects.any { it.id == project.id } && model.state.value.translationModelReady }
        val opener = hasContentDescription("Open latest project") and hasAnyAncestor(hasTestTag("guard-qa-mounted"))
        waitEnabled(opener); ui.onNode(opener and isEnabled()).performClick()
        ui.waitUntil(15_000) { model.state.value.active?.id == project.id && !model.state.value.running }
        idle(model)
    }
    private fun saveThroughFiles(label: String, model: StudioViewModel, expectedInfo: String) {
        val monitor = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action == Intent.ACTION_CREATE_DOCUMENT)
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri)
                return null
            }
        }
        inst.addMonitor(monitor)
        try {
            waitEnabled(hasText(label))
            ui.onAllNodesWithText(label).onLast().assertIsEnabled().performScrollTo().performClick()
            tapPicker { it.equals("Save", ignoreCase = true) }
            ui.waitUntil(25_000) { model.state.value.info == expectedInfo }
            idle(model); assertEquals(expectedInfo, model.state.value.info)
        } finally { inst.removeMonitor(monitor) }
    }

    private fun verifiedRetry(model: StudioViewModel, want: StudioEnglishTrack) {
        // Assert that the file itself is now genuinely readable. A tap must still be delivered
        // and publish that exact version; an idle clock alone isn't a completed user action.
        assertEquals(want, store.loadEnglish(project.id))
        val events = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val observer = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
            model.state.collect { events.add((if (it.running) "busy/" else "idle/") +
                (it.englishIssue?.name ?: "readable") + (if (it.englishTrack == null) "/no-track" else "/track")) }
        }
        try {
            ui.onNodeWithText("Retry reading English").assertIsEnabled().performScrollTo().performClick()
            try { ui.waitUntil(12_000) { !model.state.value.running && model.state.value.englishTrack == want } }
            catch (e: Throwable) { throw AssertionError("Retry tap did not load readable English; events=" + events.toList().takeLast(20), e) }
        } finally { observer.cancel() }
        idle(model)
    }

    private fun protectedControls() {
        // Disk work can finish before its final enabled frame is laid out by the queued dispatcher.
        waitEnabled(hasText("Retry reading English"))
        ui.onNodeWithText("Translate to English").assertIsNotEnabled()
        ui.onNodeWithText("Retry reading English").assertIsEnabled()
        ui.onNodeWithText("Save Japanese SRT").assertIsEnabled()
        ui.onNodeWithText("View English").assertDoesNotExist()
        ui.onNodeWithText("Save previous English SRT").assertDoesNotExist()
        ui.onNodeWithText("Save English SRT").assertDoesNotExist()
    }

    @Test fun openingDamagedEnglishCannotReplaceItEvenThroughDirectTranslation() {
        seed(); val bad = damaged; file.writeBytes(bad)
        open { model, probe ->
            // Old UI offers a real, enabled Translate. Press it when possible; even direct entry must refuse.
            if (ui.onAllNodes(hasText("Translate to English") and isEnabled()).fetchSemanticsNodes().isNotEmpty()) {
                ui.onNodeWithText("Translate to English").performScrollTo().performClick(); idle(model)
            }
            inst.runOnMainSync { model.translateEnglish(2) }; idle(model)
            assertArrayEquals("Opening damaged English and pressing Translate overwrote the surviving bytes", bad, file.readBytes())
            assertEquals("No decoder should run on damaged English", 0, probe.calls)
            protectedControls()
            val out = File(app.cacheDir, "ja-rescue.srt")
            inst.runOnMainSync { model.export(Uri.fromFile(out), false) }; idle(model)
            assertEquals(edited, StudioSrtImport.parseProject(out.readBytes()))
            protectedControls() // A successful Japanese export cleared the ordinary error/info banner.
            ui.onNodeWithText("Export").performClick()
            ui.onNodeWithText("Save project backup").assertIsNotEnabled()
            ui.onNodeWithText("Restore project backup").assertIsEnabled()
            assertTrue(runCatching { store.portableSnapshot(project, edited) }.isFailure)
            checkJapanese()
            val publicLog = model.debugLogToCopy()
            assertTrue(publicLog.contains("Reading saved English"))
            assertFalse(listOf(project.title, project.id, "content://", "/data/", ".en.cues", english.cues.first().text)
                .any { publicLog.contains(it) })
        }
    }

    /** CI terminates the prior process without clearing the project or its damaged sidecar. */
    @Test fun coldRetryReadsTheRecoveredOriginalWithoutWritingAnyTrack() {
        assertArrayEquals("Prior process must have left the damaged English alone", damaged, file.readBytes())
        open { model, probe ->
            protectedControls()
            ui.onNodeWithText("Retry reading English").performScrollTo().performClick(); idle(model)
            protectedControls(); assertArrayEquals(damaged, file.readBytes())
            // The app already knows this project had English; temporary disappearance is no permission to replace it.
            val displaced = File(dir, "qa-displaced-fragment")
            assertTrue(file.renameTo(displaced))
            ui.onNodeWithText("Retry reading English").performScrollTo().performClick(); idle(model)
            protectedControls(); assertFalse(file.exists()); assertArrayEquals(damaged, displaced.readBytes())
            // Simulate storage recovery: the original bytes become readable again. The APP must only read.
            val good = originalEnglish.readBytes(); file.writeBytes(good)
            val stamp = 1_600_000_000_000L
            assertTrue(file.setLastModified(stamp))
            verifiedRetry(model, english)
            ui.onNodeWithText("Retry reading English").assertDoesNotExist()
            assertEquals(english, model.state.value.englishTrack)
            assertTrue(model.state.value.englishStale)
            ui.onNodeWithText("Save previous English SRT").assertIsEnabled()
            ui.onNodeWithText("View English").performScrollTo().performClick()
            ui.onNodeWithText("Earlier English track").assertExists()
            ui.onNodeWithText(english.cues.first().text).assertExists()
            val monitor = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                    if (intent.action == Intent.ACTION_CREATE_DOCUMENT)
                        intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI, folderUri)
                    return null
                }
            }
            inst.addMonitor(monitor)
            try {
                // The sheet and the underlying screen may each contain a Save button: exercise the sheet.
                ui.onAllNodesWithText("Save previous English SRT").onLast().performScrollTo().performClick()
                tapPicker { it.equals("Save", ignoreCase = true) }
                ui.waitUntil(25_000) { model.state.value.info == "English SRT saved." || model.state.value.error != null }
                idle(model)
                assertEquals("English SRT saved.", model.state.value.info)
            } finally { inst.removeMonitor(monitor) }
            assertArrayEquals(good, file.readBytes()); assertEquals(stamp, file.lastModified())
            assertEquals(0, probe.calls); checkJapanese()
        }
    }

    @Test fun anUnreadableNonFileIsNotAnAbsentTranslation() {
        seed()
        val kept = File(dir, "qa-kept-readable-english")
        assertTrue(file.renameTo(kept)); assertTrue(file.mkdir())
        val survivor = File(file, "actual-survivor"); survivor.writeBytes(kept.readBytes())
        open { _, probe ->
            assertTrue("A nonregular existing English sidecar was reported as absent", runCatching { store.loadEnglish(project.id) }.isFailure)
            protectedControls()
            assertArrayEquals(originalEnglish.readBytes(), survivor.readBytes())
            assertArrayEquals(originalEnglish.readBytes(), kept.readBytes())
            assertEquals(0, probe.calls); checkJapanese()
        }
    }

    @Test fun differingLegacyCopiesAreNotSilentlyRenamedOnOpen() {
        seed()
        val good = originalEnglish.readBytes()
        val backup = File(file.path + ".bak"); val fragment = damaged
        backup.writeBytes(fragment)
        open { _, _ ->
            assertArrayEquals("Reading English silently destroyed the readable base", good, file.readBytes())
            assertTrue("Reading English consumed the competing backup", backup.isFile)
            assertArrayEquals(fragment, backup.readBytes()); protectedControls(); checkJapanese()
        }
    }

    @Test fun aChangedValidTrackIsNotReplacedBeforeDecodingStarts() {
        seed()
        open { model, probe ->
            assertEquals(english, model.state.value.englishTrack)
            store.saveEnglish(project.id, newer)
            val surviving = file.readBytes()
            ui.onNodeWithText("Update English").performScrollTo().performClick(); idle(model)
            assertEquals("English changed since opening; do not even start the decoder", 0, probe.calls)
            assertArrayEquals(surviving, file.readBytes()); protectedControls()
            verifiedRetry(model, newer)
            assertEquals(newer, model.state.value.englishTrack)
            assertArrayEquals(surviving, file.readBytes()); checkJapanese()
        }
    }

    @Test fun damageDuringTranslationCannotBeOverwrittenAtPublish() {
        seed()
        open { model, probe ->
            val bad = damaged
            probe.atDecode = { file.writeBytes(bad) }
            ui.onNodeWithText("Update English").performScrollTo().performClick(); idle(model)
            assertEquals(1, probe.calls)
            assertArrayEquals("Commit overwrote English that became unreadable during decoding", bad, file.readBytes())
            protectedControls(); checkJapanese()
        }
    }

    @Test fun changedEnglishDuringExportDoesNotTruncateTheDestination() {
        seed()
        open { model, probe ->
            val out = File(app.cacheDir, "already-filled.en.srt")
            val sentinel = "Selected destination already contains text.".toByteArray()
            out.writeBytes(sentinel); val bad = damaged; file.writeBytes(bad)
            // The normal callback after choosing an English export destination.
            inst.runOnMainSync { model.exportEnglish(Uri.fromFile(out)) }; idle(model)
            assertArrayEquals("Export opened/truncated its destination before rechecking saved English", sentinel, out.readBytes())
            assertArrayEquals(bad, file.readBytes()); protectedControls()
            saveThroughFiles("Save last opened English copy", model, "Last opened English copy exported. The project was not changed.")
            assertArrayEquals(bad, file.readBytes()); assertArrayEquals(sentinel, out.readBytes())
            protectedControls()
            // Last-opened rescue is not represented as a saved/cold-recoverable version.
            ui.onNodeWithText("Projects").performScrollTo().performClick()
            openLatest(model)
            protectedControls(); ui.onNodeWithText("Save last opened English copy").assertDoesNotExist()
            assertEquals(0, probe.calls); checkJapanese()
        }
    }

    @Test fun onlyUncommittedStagingIsNotPresentedAsNewOrDeleted() {
        seed(); val stage = File(file.path + ".new")
        assertTrue(file.renameTo(stage))
        open { _, probe ->
            assertTrue("A lone surviving staging copy is not a confirmed absence", runCatching { store.loadEnglish(project.id) }.isFailure)
            protectedControls(); assertFalse(file.exists())
            assertArrayEquals(originalEnglish.readBytes(), stage.readBytes()); assertEquals(0, probe.calls)
            checkJapanese()
        }
    }

    @Test fun saveTheSoleReadableLegacyCandidateAsASeparateFileWithoutRepairingTheProject() {
        seed()
        val base = originalEnglish.readBytes()
        val fragment = damaged
        val backup = File(file.path + ".bak"); backup.writeBytes(fragment)
        open { model, probe ->
            protectedControls()
            saveThroughFiles("Save readable English copy", model, "Readable English copy exported. The project was not changed.")
            // This export neither selects a winning version nor clears the translation hold.
            protectedControls(); assertNull(model.state.value.englishTrack)
            assertArrayEquals(base, file.readBytes()); assertArrayEquals(fragment, backup.readBytes())
            assertEquals(0, probe.calls); checkJapanese()
        }
    }

    @Test fun differingReadableBaseAndBackupAreNeverAutomaticallyChosenForRecoveryExport() {
        seed()
        val bytes = originalEnglish.readBytes()
        val alternative = bytes.toString(Charsets.UTF_8).replace("Afternoon.", "Evening.").toByteArray()
        assertFalse(alternative.contentEquals(bytes))
        val backup = File(file.path + ".bak"); backup.writeBytes(alternative)
        open { _, probe ->
            protectedControls()
            ui.onNodeWithText("Save readable English copy").assertDoesNotExist()
            assertArrayEquals(bytes, file.readBytes()); assertArrayEquals(alternative, backup.readBytes())
            assertEquals(0, probe.calls); checkJapanese()
        }
    }

    @Test fun aSoleReadableLegacyBackupCanBeOpenedAndExportedWithoutRenamingIt() {
        seed(); val backup = File(file.path + ".bak")
        assertTrue(file.renameTo(backup)); val exact = backup.readBytes()
        open { model, probe ->
            assertEquals(english, model.state.value.englishTrack)
            ui.onNodeWithText("Save previous English SRT").assertIsEnabled()
            val target = File(app.cacheDir, "legacy.en.srt")
            inst.runOnMainSync { model.exportEnglish(Uri.fromFile(target)) }; idle(model)
            assertEquals(english.cues, StudioSrtImport.parseProject(target.readBytes()))
            assertFalse("Opening a sole backup should not rename it as a side effect", file.exists())
            assertArrayEquals(exact, backup.readBytes()); assertEquals(0, probe.calls); checkJapanese()
        }
    }

    @Test fun invalidUtf8TrailingDataAndInvalidSavedFieldsCannotBeExportedAsValidEnglish() {
        seed()
        val bytes = originalEnglish.readBytes()
        val json = bytes.toString(Charsets.UTF_8)
        val brokenEncoding = bytes.copyOf()
        val offset = json.indexOf("Afternoon.")
        assertTrue(offset > 0)
        brokenEncoding[json.substring(0, offset).toByteArray(Charsets.UTF_8).size] = 0xff.toByte()
        val bad = linkedMapOf(
            "invalid UTF-8" to brokenEncoding,
            "unpaired escaped high surrogate" to json.replace("Afternoon.", "\\ud800").toByteArray(),
            "unpaired escaped low surrogate" to json.replace("Afternoon.", "\\udc00").toByteArray(),
            "trailing document" to (json + " { }").toByteArray(),
            "empty cue array" to JSONObject(json).put("cues", JSONArray()).toString().toByteArray(),
            "false revision" to JSONObject(json).put("japaneseRevision", "missing").toString().toByteArray(),
            "unsupported settings" to JSONObject(json).put("contextLines", 11).toString().toByteArray()
        )
        val accepted = mutableListOf<String>()
        for ((kind, sample) in bad) {
            file.writeBytes(sample)
            if (runCatching { store.loadEnglish(project.id) }.isSuccess) accepted.add(kind)
            assertArrayEquals("Reading altered a rejected English sidecar: " + kind, sample, file.readBytes())
        }
        file.writeBytes(json.replace("Afternoon.", "Paper \\ud83d\\udcc4.").toByteArray())
        assertEquals("Paper \uD83D\uDCC4.", store.loadEnglish(project.id)!!.cues.first().text)
        assertEquals("Malformed English was treated as a saved translation", emptyList<String>(), accepted)
        checkJapanese()
    }
}
