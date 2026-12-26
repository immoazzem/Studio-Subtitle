package com.studiosubtitle

import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Normal Activity, production view model and text translator. CI substitutes only the
 * pinned descriptor with a loopback fixture, which is deliberately NOT a working model. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TranslationModelReadinessTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()
    private val pin get() = StudioTranslationModel.file
    private val good get() = ByteArray(524319) { ((it * 17 + 29) and 255).toByte() }.also {
        "GGUF".toByteArray().copyInto(it); it[4] = 3; it.fill(0, 5, 24)
    }
    private val bad get() = good.also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
    private val asset get() = File(store.models, pin.name)
    private val project = StudioProject("qa-translation-readiness", "", "Model check.srt", -1,
        StudioMode.SUBTITLE_ONLY, "qa-model-check", 1L)
    private val englishFile get() = File(app.filesDir, "studio/projects/" + project.id + ".en.cues")
    private val oldEnglish get() = File(app.cacheDir, "translation-qa-original-english")
    private val oldJapanese get() = File(app.cacheDir, "translation-qa-original-japanese")
    private val japaneseFile get() = StudioMediaResultFiles(File(app.filesDir,"studio/projects")).current(project.id).edited
    private fun requireFixture() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("translationPin") == "loopback")
        assertEquals("http://127.0.0.1:38373/translator.gguf", pin.url)
        assertEquals(good.size.toLong(), pin.bytes)
    }
    private fun seed(bytes: ByteArray?) {
        requireFixture()
        store.storeSubtitleImport(project, before, raw); store.saveCues(project.id, edited, true); store.saveEnglish(project.id, english)
        oldEnglish.writeBytes(englishFile.readBytes()); oldJapanese.writeBytes(japaneseFile.readBytes())
        bytes?.let { asset.writeBytes(it) }
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
    }
    private fun unchanged() {
        assertArrayEquals(oldEnglish.readBytes(), englishFile.readBytes()); assertArrayEquals(oldJapanese.readBytes(), japaneseFile.readBytes())
        assertArrayEquals(raw, store.rawJapaneseSrt(project.id)!!.readBytes()); assertEquals(edited, store.loadCues(project.id))
        assertEquals(listOf("0009","2"), studioTranslatableCues(store.loadCues(project.id)).map { it.sourceId })
        assertEquals(english, store.loadEnglish(project.id)); assertFalse(store.audioFile(project).exists())
    }
    private fun open(block: ()->Unit) {
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.waitUntil(18_000){ vm.state.value.projects.any { it.id == project.id } }
            ui.onNodeWithContentDescription("Open latest project").performClick()
            ui.waitUntil(18_000){ vm.state.value.active?.id == project.id && !vm.state.value.running && vm.state.value.englishStale }
            idle(); block()
        }
    }
    private fun idle() {
        runBlocking { withTimeout(20_000) { vm.viewModelScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() } } }
        ui.waitForIdle()
    }
    private fun translate() { ui.onNodeWithText("Update English").assertIsEnabled().performScrollTo().performClick() }
    private fun finishedError(): String {
        ui.waitUntil(18_000){ !vm.state.value.running && vm.state.value.error != null }
        idle(); return vm.state.value.error.orEmpty()
    }
    private fun pinFailure() {
        translate()
        val message = finishedError()
        assertTrue("Expected an installed-file integrity error before native load; got: " + message,
            message.contains("integrity check", true))
        assertFalse("An altered installed model must not be reported ready", vm.state.value.translationModelReady)
        unchanged(); assertArrayEquals(bad, asset.readBytes())
    }
    @Test fun corruptExactSizeFileCannotStartInferenceAndDecliningRepairKeepsEverything() {
        seed(bad)
        open {
            pinFailure()
            translate()
            ui.onNodeWithText("Replace the offline translator?").assertExists()
            ui.onNodeWithText("Not now").performClick()
            assertFalse(vm.state.value.downloading); unchanged(); assertArrayEquals(bad, asset.readBytes())
            Log.i("StudioPinQA","PASS corrupt complete-length/single changed byte rejected before JNI; repair declined; exact project bytes stayed unchanged.")
        }
    }
    @Test fun confirmedRepairPublishesOnlyVerifiedBytesAndDoesNotRedownloadOnNextTranslate() {
        seed(bad)
        open {
            pinFailure(); translate(); ui.onNodeWithText("Replace model").performClick()
            ui.waitUntil(30_000) { !vm.state.value.downloading && asset.isFile && asset.readBytes().contentEquals(good) }
            idle(); assertNull(vm.state.value.error,vm.state.value.error); unchanged()
            translate()
            assertEquals("A pin-valid neutral file must reach the bundled real GGUF loader, not an integrity, unknown filename or missing-native error",
                "Could not open the local translation model.", finishedError())
            unchanged(); assertArrayEquals(good, asset.readBytes())
            Log.i("StudioPinQA","PASS confirmed Android download repaired the bytes; pin-valid neutral header reached actual llama loader, no inference or ASR.")
        }
    }
    @Test fun recheckEvenWhenAlreadyVerifiedAndOriginalTimestampRestored() {
        seed(good)
        open {
            translate()
            assertEquals("Could not open the local translation model.", finishedError())
            unchanged()
            val stamp = asset.lastModified()
            java.io.RandomAccessFile(asset,"rw").use { it.seek(pin.bytes - 1); it.write(bad.last().toInt()) }
            assertTrue(asset.setLastModified(stamp)); assertEquals(stamp,asset.lastModified())
            pinFailure()
            Log.i("StudioPinQA","PASS a same-length post-verification edit with preserved modification time was not decoded.")
        }
    }
    @Test fun missingModelOffersExplicitDownloadWithoutChangingProject() {
        seed(null)
        open {
            translate(); ui.onNodeWithText("Download the offline translator?").assertExists()
            ui.onNodeWithText("Not now").performClick()
            assertFalse(vm.state.value.downloading); assertFalse(asset.exists()); unchanged()
            Log.i("StudioPinQA","PASS missing model offered a download, cancel kept project and made no file.")
        }
    }
    @Test fun truncatedLocalCandidateIsNotAReadyModel() {
        seed(good.copyOf(4096))
        open {
            assertFalse(vm.state.value.translationModelReady); translate()
            ui.onNodeWithText("Replace the offline translator?").assertExists()
            ui.onNodeWithText("Not now").performClick()
            assertEquals(4096L, asset.length()); unchanged()
            Log.i("StudioPinQA","PASS truncated model identified, repair not forced.")
        }
    }

    @Test fun failedRepairLeavesTheOldFileAndBothSubtitleRevisionsUntouched() {
        seed(bad)
        open {
            pinFailure(); translate(); ui.onNodeWithText("Replace model").performClick()
            ui.waitUntil(30_000) { !vm.state.value.downloading && vm.state.value.error?.contains("did not pass verification") == true }
            idle(); assertArrayEquals(bad,asset.readBytes()); unchanged()
            assertFalse(store.models.listFiles().orEmpty().any { it.name.endsWith(".part") })
            Log.i("StudioPinQA","PASS an independently altered HTTP response did not replace the pre-existing model or subtitles.")
        }
    }
    @Test fun anotherLocalCopyCanBeCheckedInsteadOfDownloadingAgain() {
        seed(bad)
        assertTrue(store.legacyModels.mkdirs() || store.legacyModels.isDirectory)
        val legacy = File(store.legacyModels,pin.name).apply { writeBytes(good) }
        open {
            pinFailure()
            translate(); assertEquals("Could not open the local translation model.",finishedError())
            assertTrue(vm.state.value.translationModelReady)
            assertArrayEquals(good,legacy.readBytes()); assertArrayEquals(bad,asset.readBytes()); unchanged()
            Log.i("StudioPinQA","PASS pin-valid legacy fallback was tried locally without downloading or deleting either copy.")
        }
    }
    @Test fun cancelledIntegrityCheckIsNotRecordedAsBadOrVerified() {
        seed(good)
        var calls = 0; val stop = CancellationException("fixture pause/stop")
        try {
            StudioInstalledTranslation.withVerified(asset,{ if (++calls == 5) throw stop }) { fail("cancelled receipt reached loader") }
            fail("the cancellation was lost")
        } catch (caught: CancellationException) { assertSame(stop,caught) }
        assertEquals(StudioInstalledTranslation.State.UNCHECKED,StudioInstalledTranslation.state(asset))
        assertArrayEquals(good,asset.readBytes()); unchanged()
        Log.i("StudioPinQA","PASS cancel during streaming left the file eligible for a local retry, without a false receipt.")
    }
    @Test fun reopenedPathCannotChangeWhatTheVerifiedDescriptorReads() {
        seed(good)
        val replacement = File(store.models, "qa-replacement").apply { writeBytes(bad) }
        var readOriginal = false
        try {
            StudioInstalledTranslation.withVerified(asset,{}) { descriptor ->
                assertTrue(replacement.renameTo(asset))
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.fromFd(descriptor)).use {
                    assertArrayEquals("descriptor must start at offset zero on verified bytes",good,it.readBytes())
                }
                readOriginal = true
            }
            fail("A replaced named model must not publish a result")
        } catch(e: java.io.IOException) {
            assertTrue("expected a file change, not a failed checksum",e.message.orEmpty().contains("changed while in use"))
        }
        assertTrue(readOriginal); assertArrayEquals(bad,asset.readBytes()); unchanged()
        Log.i("StudioPinQA","PASS swapped pathname never redirected verified descriptor; result refused after the swap.")
    }

    @Test fun inconclusiveReadDoesNotPrescribeAReplacementDownload() {
        seed(good)
        var checks = 0
        try {
            StudioInstalledTranslation.withVerified(asset,{
                if (++checks == 5) throw java.io.IOException("test interrupted local read")
            }) { fail("Incomplete read reached the decoder") }
            fail("Incomplete read produced a receipt")
        } catch(e: java.io.IOException) {
            assertTrue(e.message.orEmpty().contains("tap Translate to retry"))
        }
        assertEquals(StudioInstalledTranslation.State.UNCHECKED,StudioInstalledTranslation.state(asset))
        assertArrayEquals(good,asset.readBytes()); unchanged()
        Log.i("StudioPinQA","PASS inconclusive storage read offered a local retry, not a new download.")
    }
}
