package com.studiosubtitle

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** A real Files import. Only the previous English sidecar and intentional write obstacles are fixtures. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ImportedSrtSaveJourneyTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()
    private val captions = "午後の紙。\n青い鉛筆。"
    private val proposed get() = listOf(before[0].copy(text = captions), before[1])
    private val project get() = store.projects().single()
    private val dir get() = File(app.filesDir, "studio/projects")
    private val pair get() = StudioMediaResultFiles(dir).current(project.id)
    private val journal get() = File(dir, project.id + ".media-edit")
    private val enFile get() = File(dir, project.id + ".en.cues")
    private fun ref(name: String) = File(app.cacheDir, "qa-srt-reference-" + name)
    private fun openRecent() {
        ui.waitUntil(15_000) { vm.state.value.projects.size == 1 && !vm.state.value.running }
        ui.onNodeWithContentDescription("Open latest project").assertIsEnabled().performClick()
        ui.waitUntil(15_000) { vm.state.value.active?.id == project.id && !vm.state.value.running }
    }
    private fun importWithPriorEnglish() {
        assertTrue("Use a clean disposable app for this import", store.projects().isEmpty())
        realPickers {
            ui.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("Import SRT"))
            ui.onNodeWithText("Import SRT").assertIsEnabled().performClick()
            tapPicker { it == "Paper QA.srt" || it == "Paper QA" }
            ui.waitUntil(20_000) { vm.state.value.active != null && !vm.state.value.running || vm.state.value.error != null }
        }
        assertNull(vm.state.value.error, vm.state.value.error)
        assertEquals("Paper QA.srt", project.title)
        assertTrue(project.mode.subtitleOnly && project.uri.isEmpty())
        assertArrayEquals(raw, pair.raw.readBytes())
        assertEquals(before, store.loadCues(project.id))
        store.saveEnglish(project.id, english)
        ref("en").writeBytes(enFile.readBytes()); ref("ja").writeBytes(pair.edited.readBytes())
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        ui.onNodeWithText("Projects").performScrollTo().performClick()
        openRecent()
        assertEquals(english, vm.state.value.englishTrack)
        assertFalse(vm.state.value.englishStale)
    }
    private fun obstruct(base: File): File {
        val blocked = File(base.path + ".new")
        assertTrue("Fixture needs an empty staging path", blocked.mkdir())
        File(blocked, "keep").writeText("QA")
        return blocked
    }
    private fun unblock(blocked: File) {
        assertTrue("The actual staging obstacle must still exist", File(blocked, "keep").delete())
        assertTrue(blocked.delete())
    }
    private fun tapSave() {
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        ui.onNodeWithText(before[0].text).performClick()
        ui.onNodeWithText("Edit cue 0009").assertExists()
        ui.onNode(hasSetTextAction()).performTextReplacement(captions)
        ui.onNodeWithText("Save cue").assertIsEnabled().performClick()
    }
    private fun saw(label: String) {
        ui.waitUntil(12_000) { ui.onAllNodesWithText(label, substring = true).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(label, substring = true).assertIsDisplayed()
    }
    private fun waitForAttempt() {
        // The previous implementation reports only the editor's inline failure, not a durable draft.
        ui.waitUntil(15_000) {
            ui.onAllNodesWithText("Could not save this cue", substring = true).fetchSemanticsNodes().isNotEmpty() ||
                ui.onAllNodesWithText("Retry save").fetchSemanticsNodes().isNotEmpty() ||
                vm.state.value.cues == proposed
        }
    }
    private fun othersUnchanged() {
        assertArrayEquals("Original imported bytes must keep UTF-16 BOM and CRLF", raw, pair.raw.readBytes())
        assertArrayEquals("Previous English sidecar was rewritten", ref("en").readBytes(), enFile.readBytes())
        assertEquals(english, store.loadEnglish(project.id))
        assertFalse(store.audioFile(project).exists())
    }
    private fun beforeSave() {
        assertArrayEquals("Failed edit rewrote Japanese", ref("ja").readBytes(), pair.edited.readBytes())
        assertEquals(before, store.loadCues(project.id))
        assertEquals(before, vm.state.value.cues)
        assertEquals(english, vm.state.value.englishTrack)
        assertFalse("The last confirmed English must still match", vm.state.value.englishStale)
        othersUnchanged()
    }
    private fun afterSave() {
        assertEquals(listOf(Triple("0009", 3011L, 5007L), Triple("2", 53L, 3319L)),
            store.loadCues(project.id).map { Triple(it.sourceId, it.startMs, it.endMs) })
        assertEquals(proposed, store.loadCues(project.id))
        assertEquals(proposed, vm.state.value.cues)
        assertTrue("A completed Japanese edit must mark the same English previous", vm.state.value.englishStale)
        othersUnchanged()
    }
    @Test fun pickerEditFailsWithoutChangingTheImportedProject() {
        ActivityScenario.launch(MainActivity::class.java).use {
            importWithPriorEnglish()
            obstruct(pair.edited); tapSave(); waitForAttempt()
            beforeSave()
            assertTrue("No verified restart draft exists after the imported-SRT write failure", journal.isFile)
            saw("Your draft is kept in this project")
            saw("Retry save")
            val diagnostics = vm.debugLogToCopy()
            assertTrue(diagnostics.contains("Saving imported SRT cue edits"))
            assertFalse(listOf(project.id, project.title, captions, ".new", "/data/", "content://")
                .any { diagnostics.contains(it, ignoreCase = true) })
            // Optional external-boundary repetition. The runner kills this same app while the
            // normal error dialog is on screen; it does not close the Activity or call Retry first.
            if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("killAtWarning") == "true") {
                File(app.cacheDir, "srt-qa-visible-warning").writeText("ready")
                Thread.sleep(90_000)
                fail("The external Android runner did not stop the app at the warning.")
            }
        }
    }
    /** CI first kills the preceding app process and checks that its PID is gone. */
    @Test fun coldReopenRecoversExactTextWithoutChangingThePriorEnglish() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecent()
            beforeSave()
            saw("Retry save")
            unblock(File(pair.edited.path + ".new"))
            ui.onNodeWithText("Retry save").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == proposed }
            afterSave()
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            ui.onNodeWithText("Save previous English SRT").assertExists()
            assertFalse("Confirmed draft wasn't consumed", journal.exists())
        }
    }
    @Test fun coldReopenAfterRetryShowsOnlyTheVerifiedEdit() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openRecent(); afterSave()
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
            ui.onNodeWithText(captions).assertExists()
        }
    }
    @Test fun unavailableJournalWarnsAndRetriesInMemoryAfterRecreation() {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            importWithPriorEnglish()
            val blocked = obstruct(journal)
            tapSave(); waitForAttempt()
            beforeSave(); saw("only in memory")
            assertFalse("Don't advertise an unverified record as durable", journal.exists())
            activity.recreate()
            saw("only in memory")
            unblock(blocked); ui.onNodeWithText("Retry save").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == proposed }
            afterSave()
        }
    }
    @Test fun oldImportedDraftCannotReplaceANewerSavedRevision() {
        ActivityScenario.launch(MainActivity::class.java).use {
            importWithPriorEnglish()
            val blocked = obstruct(pair.edited)
            tapSave(); waitForAttempt(); beforeSave()
            saw("Retry save"); unblock(blocked)
            val newer = listOf(before[0], before[1].copy(text = "別の紙。"))
            store.saveCues(project.id, newer, verify = true)
            ui.onNodeWithText("Retry save").performClick()
            saw("Saved subtitles changed")
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            assertEquals(newer, store.loadCues(project.id))
            ui.onNodeWithText("Discard draft").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == newer }
            assertTrue(vm.state.value.englishStale)
            assertFalse(journal.exists()); othersUnchanged()
        }
    }

    @Test fun reopeningWithADamagedJournalDoesNotTouchImportedTracks() {
        ActivityScenario.launch(MainActivity::class.java).use {
            importWithPriorEnglish()
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
            ui.onNodeWithText("Projects").performScrollTo().performClick()
            journal.writeText("{")
            openRecent()
            saw("Edit draft could not be read")
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            beforeSave()
            ui.onNodeWithText("Discard draft").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue }
            assertFalse(journal.exists())
            beforeSave()
        }
    }
}
