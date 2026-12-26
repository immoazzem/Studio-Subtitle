package com.studiosubtitle

import android.content.ClipboardManager
import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Only runs on a disposable, clean emulator. Never print clipboard, paths, provider errors or captions. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PipelineCopyDiagnosticsJourneyTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()

    private val fixtureName = "QA-paper-lantern.ssproject"
    private val privateSentence = "The QA paper lantern is in the cupboard."
    private val qaFilename = "QA-mint-envelope.srt"

    private fun clip(scenario: ActivityScenario<MainActivity>): String {
        // Read ClipboardManager as the foreground target app, not an ADB scraper or a mock.
        var value: String? = null
        scenario.onActivity { activity ->
            val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip
            assertTrue("The action did not replace the Android clipboard with diagnostics",
                clip?.description?.label?.toString() == "Studio Subtitle debug log")
            assertTrue("Diagnostics must be one plain text item", clip?.itemCount == 1)
            assertTrue("Diagnostics attached a URI", clip?.getItemAt(0)?.uri == null)
            value = clip?.getItemAt(0)?.text?.toString()
        }
        return requireNotNull(value)
    }

    private fun emptyClipboard(scenario: ActivityScenario<MainActivity>) {
        // A previous copy must never satisfy the next tap (especially after a process restart).
        scenario.onActivity { activity ->
            val clipboard = activity.getSystemService(ClipboardManager::class.java)
            clipboard.clearPrimaryClip()
            assertFalse("Disposable emulator clipboard did not clear", clipboard.hasPrimaryClip())
        }
    }

    private fun copyFromQueue(scenario: ActivityScenario<MainActivity>): String {
        ui.onNodeWithText("Queue").performClick()
        ui.onNode(hasScrollToIndexAction()).performScrollToKey("detail")
        emptyClipboard(scenario)
        ui.onNodeWithText("Copy debug log").performClick()
        return clip(scenario)
    }

    private fun copyOnPipeline(scenario: ActivityScenario<MainActivity>): String {
        emptyClipboard(scenario)
        ui.onNodeWithText("Copy debug log").assertIsDisplayed().performClick()
        return clip(scenario)
    }

    private fun safe(value: String) {
        // Deliberately assert with fixed messages; JUnit must not print either clipboard content.
        assertTrue("Lost runtime information", value.contains("Android API "))
        assertFalse("Private file or content details entered the clipboard", listOf(fixtureName,
            "paper-lantern", qaFilename, "mint-envelope", privateSentence, "StudioProjectQa",
            "content://", "file://", "/data/", "/storage/").any { value.contains(it, true) })
    }

    private fun hasFailure(value: String, stage: String, type: String) {
        safe(value)
        assertTrue("Copied report omitted the failed local operation", value.contains(stage))
        assertTrue("Missing elapsed time and exception category",
            Regex("""\[[0-9]+\.[0-9] s\] Failed: """ + Regex.escape(type) + "$", RegexOption.MULTILINE)
                .containsMatchIn(value))
        assertFalse("Incorrect empty-run fallback", value.contains("No debug run"))
    }

    @Test fun rejectedRealFilePickerReportsFailureOnExistingQueueCopy() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            ui.onNodeWithText("Export").performClick()
            realPickers {
                ui.onNodeWithText("Restore project backup").performClick()
                tapPicker { it == fixtureName || it == fixtureName.substringBeforeLast('.') }
                ui.waitUntil(20_000) { !vm.state.value.running && vm.state.value.error != null }
            }
            assertTrue("Real reader did not reject the synthetic invalid document",
                vm.state.value.error?.contains("Invalid or damaged Studio project backup") == true)
            assertTrue("No project should be created by a rejected restore", store.projects().isEmpty())
            val copied = copyFromQueue(scenario)
            hasFailure(copied, "Restoring subtitle project", "IOException")
            assertFalse("Do not copy exception messages", copied.contains("Invalid or damaged Studio"))
        }
    }

    /** CI force-stops between the preceding real restore and this clean Activity/process launch. */
    @Test fun pipelineCopiesThePersistedFailureAfterProcessRestart() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue("Unexpected surviving in-memory error", vm.state.value.error == null)
            ui.onNodeWithText("Pipeline").performClick()
            hasFailure(copyOnPipeline(scenario), "Restoring subtitle project", "IOException")
        }
    }

    @Test fun foregroundProviderDetailIsNotAnExportableDiagnostic() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val missing = File(app.cacheDir, qaFilename)
            assertFalse(missing.exists())
            // Arrange a real background operation without downloading assets or granting a permission.
            // Then read a missing file: Android puts the synthetic private basename in the exception.
            inst.runOnMainSync { vm.restoreModelsFromBackup(listOf(Uri.fromFile(missing))) }
            ui.waitUntil(15_000) { !vm.state.value.running && vm.state.value.error?.contains("not restored") == true }
            ui.onNodeWithText("Pipeline").performClick()
            val before = copyOnPipeline(scenario)
            safe(before)
            assertTrue("Background job evidence missing", before.contains("Checking model backup files"))
            assertFalse("New background run carried a stale failing restore", before.contains("Restoring subtitle project"))
            inst.runOnMainSync { vm.select(Uri.fromFile(missing), StudioMode.SUBTITLE_ONLY) }
            ui.waitUntil(15_000) { !vm.state.value.running && vm.state.value.error?.contains(qaFilename) == true }
            val after = copyOnPipeline(scenario)
            hasFailure(after, "Reading subtitles", "FileNotFoundException")
            assertTrue("Local failure erased prior pipeline stages", after.contains("Checking model backup files"))
            assertTrue("Prior background error type lost", after.contains("Model restore rejected:"))
            // A successful lightweight file-open must not replace the useful pipeline/failure diagnostics.
            val good = File(app.cacheDir, "QA-neutral-valid.srt")
            good.writeText("1\n00:00:00,000 --> 00:00:01,000\n$privateSentence\n")
            inst.runOnMainSync { vm.select(Uri.fromFile(good), StudioMode.SUBTITLE_ONLY) }
            ui.waitUntil(15_000) { !vm.state.value.running && vm.state.value.active?.mode == StudioMode.SUBTITLE_ONLY }
            val final = copyOnPipeline(scenario)
            assertTrue("Ordinary successful navigation/import replaced evidence", final == after)
            safe(final)
        }
    }
}
