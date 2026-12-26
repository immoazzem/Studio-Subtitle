package com.studiosubtitle

import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Only on a clean disposable device. No user documents, recognizer, translator or permission change. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MediaEditorSaveJourneyTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()
    private val id = "qa-media-caption-retry"
    private val prior = listOf(Cue(2351, 4017, "Quiet paper.", "0901"), Cue(137, 1029, "Small lantern.", "17"))
    private val revised = listOf(prior[0].copy(text = "Folded paper."), prior[1])
    private val track = StudioEnglishTrack(studioCueFingerprint(prior), "QA fixture", 0,
        listOf(prior[0].copy(text = "First translation."), prior[1].copy(text = "Second translation.")))
    private val projects get() = File(app.filesDir, "studio/projects")
    private val pair get() = StudioMediaResultFiles(projects).current(id)
    private val translation get() = File(projects, "$id.en.cues")
    private fun reference(name: String) = File(app.cacheDir, "qa-editor-reference-$name")
    private fun stage() = File(pair.edited.path + ".new")

    private fun seed() {
        val missing = File(app.cacheDir, "qa-missing-lantern.wav")
        assertFalse("Fixture unexpectedly has playable media", missing.exists())
        val p = StudioProject(id, Uri.fromFile(missing).toString(), "Paper audio", 0,
            StudioMode.AUDIO, "qa-neutral-source", 1L)
        val disk = store
        // A normal completed media result in its selected slot. Raw is intentionally different.
        disk.saveMediaResult(id, prior, prior.map { it.copy(text = "Raw fixture.") }) {}
        disk.saveEnglish(id, track)
        disk.save(p, verify = true)
        listOf("ja" to pair.edited, "raw" to pair.raw, "en" to translation).forEach { (key, file) ->
            reference(key).writeBytes(file.readBytes())
        }
    }

    private fun openLatest() {
        ui.waitUntil(15_000) { vm.state.value.projects.any { it.id == id } }
        ui.onNodeWithContentDescription("Open latest project").assertIsEnabled().performClick()
        ui.waitUntil(15_000) { vm.state.value.active?.id == id && !vm.state.value.running }
    }

    private fun shown(label: String, partial: Boolean = false) {
        ui.waitUntil(15_000) { ui.onAllNodesWithText(label, substring = partial).fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(label, substring = partial).assertIsDisplayed()
    }

    private fun startFailure() {
        // AtomicFile's normal output path is not writable as a file. Make it NONEMPTY:
        // AtomicFile.openRead's best-effort cleanup must not accidentally remove this fault.
        val blocked = stage()
        assertTrue("The synthetic staging path was not available", blocked.mkdir())
        File(blocked, "keep").writeText("QA")
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        ui.onNodeWithContentDescription("Edit cue 1").performScrollTo().performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement(revised[0].text)
        ui.onNodeWithText("Save").performScrollTo().performClick()
        ui.waitUntil(15_000) { vm.state.value.error != null || vm.debugLogToCopy().contains("Saving media cue edits") }
        assertTrue("Fault did not remain at the real staging boundary", blocked.isDirectory)
        assertOldBytes()
    }

    private fun removeFailure() {
        assertTrue("Missing staging fixture sentinel", File(stage(), "keep").delete())
        assertTrue("Staging obstacle not removed", stage().delete())
    }
    private fun assertOthers() {
        assertTrue("Raw Japanese was replaced", pair.raw.readBytes().contentEquals(reference("raw").readBytes()))
        assertTrue("Previous English was replaced", translation.readBytes().contentEquals(reference("en").readBytes()))
        assertTrue("English content or identity changed", store.loadEnglish(id) == track)
    }
    private fun assertOldBytes() {
        assertOthers()
        assertTrue("Failed write replaced the committed Japanese file", pair.edited.readBytes().contentEquals(reference("ja").readBytes()))
        assertTrue("Previously saved cue text, IDs, order or times changed", store.loadCues(id) == prior)
    }
    private fun assertNew() {
        assertOthers()
        assertTrue("Confirmed Japanese lost its text, original row order, IDs or millisecond bounds",
            store.loadCues(id) == revised && vm.state.value.cues == revised)
        assertTrue("Existing English must be marked previous only after Japanese commits",
            vm.state.value.englishTrack == track && vm.state.value.englishStale)
    }
    private fun privateCopy(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.getSystemService(ClipboardManager::class.java).clearPrimaryClip() }
        ui.onNodeWithText("Pipeline").performClick()
        ui.onNodeWithText("Copy debug log").assertIsDisplayed().performClick()
        scenario.onActivity {
            val clip = it.getSystemService(ClipboardManager::class.java).primaryClip
            assertTrue("No plain-text diagnostic was copied", clip?.itemCount == 1 && clip.getItemAt(0).uri == null)
            val text = clip?.getItemAt(0)?.text?.toString().orEmpty()
            assertTrue("Copy omitted the fixed editor operation and I/O failure", text.contains("Saving media cue edits") &&
                Regex("Failed: (FileNotFoundException|IOException)").containsMatchIn(text))
            val forbidden = listOf(id, "Paper audio", "qa-missing", ".cues", ".new", "file://", "/data/",
                "Raw fixture.") + (prior + revised + track.cues).map { it.text }
            assertFalse("Private project details reached the clipboard", forbidden.any { word -> text.contains(word, true) })
        }
    }

    @Test fun draftCanRetryAfterFailureAndActivityRecreation() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openLatest(); startFailure()
            assertTrue("Unconfirmed Japanese or stale English was displayed as committed",
                vm.state.value.cues == prior && !vm.state.value.englishStale)
            shown("Retry save")
            scenario.recreate()
            shown("Retry save")
            val receipt = File(projects, "$id.media-edit").readBytes()
            removeFailure()
            ui.onNodeWithText("Retry save").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && store.loadCues(id) == revised }
            assertNew()
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            ui.onNodeWithContentDescription("Undo").assertIsEnabled().performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == prior }
            assertOldBytes()
            assertFalse("Undo must restore matching English", vm.state.value.englishStale)
            ui.onNodeWithContentDescription("Redo").assertIsEnabled().performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == revised }
            assertNew()
            privateCopy(scenario)
            // Re-create the private bytes that would remain if death occurred after commit but
            // before journal cleanup. CI force-stops before the next case opens this same project.
            File(projects, "$id.media-edit").writeBytes(receipt)
        }
    }

    @Test fun reopenedRetryIsDurableAndEnglishIsPrevious() {
        assertTrue("Previous case must actually have staged post-commit journal bytes", File(projects, "$id.media-edit").isFile)
        ActivityScenario.launch(MainActivity::class.java).use {
            openLatest()
            assertNew()
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            assertFalse("An acknowledged draft was not consumed", File(projects, "$id.media-edit").exists())
            ui.onNodeWithContentDescription("Project tools").assertExists()
        }
    }

    @Test fun failedDraftWarnsBeforeForceStop() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openLatest(); startFailure()
            shown("Retry save")
            ui.onNodeWithText("Discard draft").assertIsDisplayed()
            assertTrue("Failed write was presented as saved", vm.state.value.cues == prior && !vm.state.value.englishStale)
        }
    }

    @Test fun coldReopenAfterFailedWriteKeepsLastConfirmedPair() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            openLatest()
            assertOldBytes()
            assertTrue("Cold reopen reported an uncommitted caption or stale translation",
                vm.state.value.cues == prior && vm.state.value.englishTrack == track && !vm.state.value.englishStale)
            shown("Retry save")
            removeFailure()
            ui.onNodeWithText("Retry save").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == revised }
            assertNew()
            privateCopy(scenario)
        }
    }

    @Test fun changedSavedTrackIsNotOverwrittenByAnOldRetry() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openLatest(); startFailure()
            shown("Retry save")
            removeFailure()
            val newer = listOf(prior[0], prior[1].copy(text = "Another edit."))
            store.saveCues(id, newer, verify = true)
            ui.onNodeWithText("Retry save").performClick()
            shown("Saved subtitles changed")
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            assertTrue("Retry replaced a newer committed revision", store.loadCues(id) == newer)
            ui.onNodeWithText("Discard draft").performClick()
            ui.waitUntil(15_000) { !vm.state.value.running && !vm.state.value.savingSubtitleCue && vm.state.value.cues == newer }
            assertOthers()
            assertTrue("English did not follow the version really on disk", vm.state.value.englishStale)
        }
    }

    @Test fun damagedPrivateDraftDoesNotReplaceAnyTrack() {
        seed()
        val journal = File(projects, "$id.media-edit")
        journal.writeText("{")
        ActivityScenario.launch(MainActivity::class.java).use {
            openLatest()
            shown("Edit draft could not be read")
            ui.onNodeWithText("Retry save").assertDoesNotExist()
            assertOldBytes()
            ui.onNodeWithText("Discard draft").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue }
            assertFalse("Unrecoverable draft survived explicit discard", journal.exists())
            assertOldBytes()
            assertTrue("Discard changed the displayed saved pair", vm.state.value.cues == prior && !vm.state.value.englishStale)
        }
    }

    @Test fun failedRecoveryWriteWarnsThatDraftIsOnlyInMemory() {
        seed()
        ActivityScenario.launch(MainActivity::class.java).use {
            openLatest()
            val blocked = File(projects, "$id.media-edit.new")
            assertTrue(blocked.mkdir())
            val sentinel = File(blocked, "keep").apply { writeText("QA") }
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
            ui.onNodeWithContentDescription("Edit cue 1").performScrollTo().performClick()
            ui.onNode(hasSetTextAction()).performTextReplacement(revised[0].text)
            ui.onNodeWithText("Save").performScrollTo().performClick()
            ui.waitUntil(15_000) { vm.debugLogToCopy().contains("Saving media cue edits") || vm.state.value.cues != prior }
            assertOldBytes()
            shown("only in memory", partial = true)
            assertTrue(sentinel.delete() && blocked.delete())
            ui.onNodeWithText("Retry save").performClick()
            ui.waitUntil(15_000) { !vm.state.value.savingSubtitleCue && vm.state.value.cues == revised }
            assertNew()
        }
    }
}
