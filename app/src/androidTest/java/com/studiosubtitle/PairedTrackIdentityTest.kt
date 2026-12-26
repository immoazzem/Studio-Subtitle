package com.studiosubtitle

import android.net.Uri
import androidx.activity.compose.setContent
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import org.junit.Rule
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PairedTrackIdentityTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private val source = "\uFEFF09001\r\n00:00:02,501 --> 00:00:04,007\r\n朝です。\r\n\r\n7\r\n00:00:01,027 --> 00:00:03,113\r\n青い空。\r\n"
    private fun idle(vm: StudioViewModel) {
        val until=android.os.SystemClock.elapsedRealtime()+15_000
        while(vm.state.value.running && android.os.SystemClock.elapsedRealtime()<until) Thread.sleep(20)
        // runWork publishes its state, then refreshes disk caches before it accepts another command.
        runBlocking { withTimeout(15_000) { vm.viewModelScope.coroutineContext[Job]?.children?.toList()?.forEach { it.join() } } }
        assertFalse("project task timed out",vm.state.value.running)
        assertNull(vm.state.value.error,vm.state.value.error)
    }
    private fun action(vm:StudioViewModel, f:()->Unit){inst.runOnMainSync(f);idle(vm)}
    @Test fun importedSavedTrackKeepsOriginalIdentifiersAndOrderWhenExported() {
        val input=File(app.cacheDir,"morning.source.srt").apply{writeText(source)}
        val out=File(app.cacheDir,"morning.saved.ja.srt")
        ActivityScenario.launch(MainActivity::class.java).use {
            val vm=app.studio
            action(vm){vm.select(Uri.fromFile(input),StudioMode.SUBTITLE_ONLY)}
            val p=requireNotNull(vm.state.value.active)
            action(vm){vm.home();vm.open(p)}
            action(vm){vm.export(Uri.fromFile(out),false)}
            val headers=out.readLines().filter{it.matches(Regex("[0-9]+"))}
            assertEquals("Original SRT numbers and file order, not chronological relabeling",listOf("09001","7"),headers)
            assertArrayEquals(source.toByteArray(),StudioStore(app).rawJapaneseSrt(p.id)?.readBytes())
        }
    }

    /** The default constructor still uses native inference. This controlled translator only exists in androidTest. */
    private class FixtureTranslator(var invalid: Boolean = false, var whenTranslating: (() -> Unit)? = null) : SavedTrackTranslator {
        override val modelName = "QA text-only provider"
        val requests = mutableListOf<StudioTranslation.Request>()
        override fun isReady(dir: File) = true
        override fun translate(model: File, source: List<Cue>, contextLines: Int, checkCancelled: () -> Unit,
                               progress: (Int, Int) -> Unit): List<Cue> =
            StudioTranslation.translateCues(source, contextLines, checkCancelled, progress) { r ->
                whenTranslating?.invoke()
                requests.add(r)
                val t = when(r.source) {
                    "静かな朝です。" -> "It is a quiet morning."
                    "青い空。" -> "A blue sky."
                    else -> "A different morning."
                }
                t.toByteArray()
            }.mapIndexed { i, c -> if (invalid && i == 0) c.copy(sourceId="wrong") else c }
    }
    private val prefs get() = app.getSharedPreferences("paired_qa",0)
    private fun mounted(provider: FixtureTranslator, run: (StudioViewModel)->Unit) {
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            lateinit var vm: StudioViewModel
            activity.onActivity { a -> vm=StudioViewModel(app,provider); a.setContent { StudioApp(vm) } }
            ui.waitUntil(15_000) { vm.state.value.translationModelReady }
            run(vm)
        }
    }
    private fun edit(vm: StudioViewModel, before: String, after: String) {
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(1)
        ui.onNodeWithText(before).performClick()
        ui.onNode(hasSetTextAction()).performTextReplacement(after)
        ui.onNodeWithText("Save cue").performClick()
        ui.waitUntil(15_000){ !vm.state.value.savingSubtitleCue && vm.state.value.cues.firstOrNull()?.text==after }
        ui.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
    }
    @Test fun editorTranslatesStoredJapaneseWithoutMediaOrModelAndKeepsRaw() {
        val provider=FixtureTranslator()
        val disk=StudioStore(app)
        // A BOM + UTF-16LE and CRLF must survive real exports verbatim, not a regenerated string.
        val raw=byteArrayOf(0xff.toByte(),0xfe.toByte())+source.removePrefix("\uFEFF").toByteArray(Charsets.UTF_16LE)
        val input=File(app.cacheDir,"daily-edit-qa-${System.nanoTime()}.srt").apply{writeBytes(raw)}
        mounted(provider){ vm ->
            action(vm){vm.select(Uri.fromFile(input),StudioMode.SUBTITLE_ONLY)}
            val p=requireNotNull(vm.state.value.active)
            assertTrue(p.uri.isEmpty())
            assertTrue(prefs.edit().putString("id",p.id).commit())
            assertTrue(input.delete())
            edit(vm,"朝です。","静かな朝です。")
            ui.onNodeWithText("Translate to English").performScrollTo().performClick()
            ui.waitUntil(20_000){!vm.state.value.running && (vm.state.value.englishTrack!=null || vm.state.value.error!=null)}
            assertNull(vm.state.value.error,vm.state.value.error)
            val en=requireNotNull(disk.loadEnglish(p.id))
            assertEquals(provider.modelName,en.model)
            assertEquals(listOf("It is a quiet morning.","A blue sky."),en.cues.map{it.text})
            assertEquals(listOf("09001","7"),en.cues.map{it.sourceId})
            assertEquals(listOf(2501L to 4007L,1027L to 3113L),en.cues.map{it.startMs to it.endMs})
            assertEquals(listOf(emptyList<String>(),listOf("静かな朝です。")),provider.requests.map{it.previousSource})
            assertArrayEquals(raw,disk.rawJapaneseSrt(p.id)!!.readBytes())
            assertTrue(en.matches(disk.loadCues(p.id)))
            assertFalse(disk.audioFile(p).exists())
        }
    }
    /** CI force-stops the app between methods. The picker source was already removed by the previous process. */
    @Test fun coldReopenExportsPairedTracksAndRejectsDamagedRetranslation() {
        val provider=FixtureTranslator(true)
        val disk=StudioStore(app)
        if (prefs.getString("id",null) == null && InstrumentationRegistry.getArguments().getString("requireColdReopen") != "true")
            editorTranslatesStoredJapaneseWithoutMediaOrModelAndKeepsRaw()
        val p=disk.projects().single{it.id==prefs.getString("id",null)}
        val raw=byteArrayOf(0xff.toByte(),0xfe.toByte())+source.removePrefix("\uFEFF").toByteArray(Charsets.UTF_16LE)
        mounted(provider){vm ->
            action(vm){vm.open(p)}
            val english=requireNotNull(vm.state.value.englishTrack)
            assertFalse(vm.state.value.englishStale)
            ui.onNodeWithText("Save English SRT").assertExists()
            ui.onNodeWithText("Save original Japanese SRT").assertExists()
            val ja=File(app.cacheDir,"reopen-ja.srt")
            val en=File(app.cacheDir,"reopen-en.srt")
            val original=File(app.cacheDir,"reopen-original.srt")
            action(vm){vm.export(Uri.fromFile(ja),false)}
            action(vm){vm.exportEnglish(Uri.fromFile(en))}
            action(vm){vm.exportRawJapanese(Uri.fromFile(original))}
            assertArrayEquals(raw,original.readBytes())
            val saved=disk.loadCues(p.id)
            assertEquals(saved,StudioSrtImport.parseProject(ja.readBytes()))
            assertEquals(english.cues,StudioSrtImport.parseProject(en.readBytes()))
            edit(vm,"静かな朝です。","雨の朝です。")
            ui.onNodeWithText("Save previous English SRT").assertExists()
            ui.onNodeWithText("Update English").performScrollTo().performClick()
            ui.waitUntil(20_000){!vm.state.value.running && vm.state.value.error!=null}
            assertTrue(vm.state.value.error.orEmpty().contains("identity or timing"))
            assertEquals(english,disk.loadEnglish(p.id))
            assertEquals("雨の朝です。",disk.loadCues(p.id).first().text)
            assertFalse(english.matches(disk.loadCues(p.id)))
            assertArrayEquals(raw,disk.rawJapaneseSrt(p.id)!!.readBytes())
            assertFalse(disk.audioFile(p).exists())
        }
    }

    @Test fun identicalLegacyReimportRestoresOnlyProvableLabelsWithoutOverwritingEdits() {
        val disk=StudioStore(app)
        val src=source.toByteArray()
        val ids=StudioSrtImport.parseProject(src)
        val p=StudioProject("qa-legacy-import", "", "legacy.srt", -1, StudioMode.SUBTITLE_ONLY, "qa", 1L)
        disk.saveCues(p.id, ids.map{it.copy(text=it.text+"ね",sourceId=null)},true); disk.save(p)
        val old=disk.loadCues(p.id)
        disk.storeSubtitleImport(p,ids,src)
        assertEquals(old.map{it.text},disk.loadCues(p.id).map{it.text})
        assertEquals(listOf("09001","7"),disk.loadCues(p.id).map{it.sourceId})
        val altered=old.mapIndexed{i,c->if(i==1)c.copy(endMs=c.endMs+1) else c}
        disk.saveCues(p.id,altered,true); disk.storeSubtitleImport(p,ids,src)
        assertEquals(altered,disk.loadCues(p.id))
    }

    @Test fun savedMediaTranscriptionPairsByProjectOrderAndRejectsChangedDiskRevision() {
        val disk=StudioStore(app)
        val missing=File(app.cacheDir,"never-created-source-qa.wav")
        assertFalse(missing.exists())
        val p=StudioProject("qa-saved-media-project", Uri.fromFile(missing).toString(), "Archive.wav",
            0, StudioMode.AUDIO, "qa-media-source", 2L)
        val saved=listOf(Cue(2501,4007,"静かな朝です。"),Cue(1027,3113,"青い空。"))
        // Seed just the normal three project files as an already-completed ASR project. No ASR is run in this test.
        disk.saveRawJapanese(p.id,saved); disk.saveCues(p.id,saved,true); disk.save(p)
        val raw=disk.rawJapaneseSrt(p.id)!!.readBytes()
        val provider=FixtureTranslator()
        mounted(provider){vm->
            action(vm){vm.open(p)}
            action(vm){vm.translateEnglish(2)}
            val english=requireNotNull(disk.loadEnglish(p.id))
            assertEquals(saved.map{it.startMs to it.endMs},english.cues.map{it.startMs to it.endMs})
            val ja=File(app.cacheDir,"media-project-ja.srt"); val en=File(app.cacheDir,"media-project-en.srt")
            action(vm){vm.export(Uri.fromFile(ja),false)}; action(vm){vm.exportEnglish(Uri.fromFile(en))}
            fun labels(bytes: ByteArray)=StudioSrtImport.parseProject(bytes).map{Triple(it.sourceId,it.startMs,it.endMs)}
            assertEquals(listOf(Triple("1",2501L,4007L),Triple("2",1027L,3113L)),labels(ja.readBytes()))
            assertEquals(labels(ja.readBytes()),labels(en.readBytes()))
            // Simulate an independent autosave during translation. The stale in-memory source
            // still matches, so only the committed-source check can protect the previous English.
            val changed=saved.mapIndexed{i,c->if(i==0)c.copy(text="別の朝です。") else c}
            provider.whenTranslating={disk.saveCues(p.id,changed,true)}
            inst.runOnMainSync{vm.translateEnglish(2)}
            ui.waitUntil(20_000){!vm.state.value.running && vm.state.value.error!=null}
            assertTrue(vm.state.value.error.orEmpty().contains("Japanese track changed"))
            assertEquals(english,disk.loadEnglish(p.id)); assertEquals(changed,disk.loadCues(p.id))
            assertArrayEquals(raw,disk.rawJapaneseSrt(p.id)!!.readBytes())
            assertFalse(missing.exists()); assertFalse(disk.audioFile(p).exists())
        }
    }

    @Test fun holdReplacementAfterOneCueForExternalKill() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("interruptProof")=="true")
        val disk=StudioStore(app)
        val p=disk.projects().single{it.id==prefs.getString("id",null)}
        val provider=FixtureTranslator()
        val marker=File(app.cacheDir,"paired-qa-inflight")
        var calls=0
        provider.whenTranslating={
            if (++calls==2) {
                // One translated row is already in memory. The CI harness kills the real process here.
                marker.writeText("one row complete; no replacement committed")
                Thread.sleep(60_000L)
                error("QA harness did not interrupt this process")
            }
        }
        mounted(provider){vm->
            action(vm){vm.open(p)}
            ui.onNodeWithText("Update English").performScrollTo().performClick()
            ui.waitUntil(15_000){marker.isFile}
            Thread.sleep(60_000L)
            fail("Expected the external Android force-stop")
        }
    }
    @Test fun processDeathMidTranslationKeepsLastCompletePairAndRaw() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("interruptProof")=="true")
        val disk=StudioStore(app)
        val p=disk.projects().single{it.id==prefs.getString("id",null)}
        val marker=File(app.cacheDir,"paired-qa-inflight")
        assertTrue(marker.readText().startsWith("one row complete"))
        mounted(FixtureTranslator()){vm->
            action(vm){vm.open(p)}
            assertTrue(vm.state.value.englishStale)
            val en=requireNotNull(vm.state.value.englishTrack)
            assertEquals(listOf("It is a quiet morning.","A blue sky."),en.cues.map{it.text})
            assertEquals(listOf("雨の朝です。","青い空。"),vm.state.value.cues.map{it.text})
            assertEquals(vm.state.value.cues.map{Triple(it.sourceId,it.startMs,it.endMs)},en.cues.map{Triple(it.sourceId,it.startMs,it.endMs)})
            assertArrayEquals(byteArrayOf(0xff.toByte(),0xfe.toByte())+source.removePrefix("\uFEFF").toByteArray(Charsets.UTF_16LE),
                disk.rawJapaneseSrt(p.id)!!.readBytes())
            ui.onNodeWithText("Save previous English SRT").assertExists()
            assertTrue(marker.delete())
        }
    }

    /** Controller proof, not an inference benchmark: the fixture delays only a single decoder response. */
    @Test fun tapPauseResumeAndStopAtAcknowledgedTranslationCheckpoints() {
        val disk = StudioStore(app)
        val raw = source.toByteArray()
        val ja = StudioSrtImport.parseProject(raw)
        val p = StudioProject("qa-paused-translation", "", "two-lines.srt", -1, StudioMode.SUBTITLE_ONLY, "qa-two", 1L)
        disk.storeSubtitleImport(p, ja, raw)
        val previous = StudioEnglishTrack(studioCueFingerprint(ja.map { it.copy(text = "Previous Japanese wording.") }), "previous local run", 2,
            ja.mapIndexed { i,c -> c.copy(text = if(i == 0) "Earlier morning." else "Earlier sky.") })
        disk.saveEnglish(p.id, previous)
        val release = List(2) { java.util.concurrent.CountDownLatch(1) }
        val entered = List(2) { java.util.concurrent.CountDownLatch(1) }
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        val translator = FixtureTranslator(whenTranslating = {
            val index = calls.getAndIncrement()
            check(index in entered.indices)
            entered[index].countDown()
            check(release[index].await(20, java.util.concurrent.TimeUnit.SECONDS)) { "Test decoder did not yield" }
        })
        try {
            mounted(translator) { vm ->
                action(vm) { vm.open(p) }
                ui.onNodeWithText("Update English").performScrollTo().performClick()
                assertTrue("First cue entered the decoder", entered[0].await(12, java.util.concurrent.TimeUnit.SECONDS))
                ui.onNodeWithText("Pause").performClick()
                ui.waitUntil(12_000) { vm.state.value.jobControl == StudioJobControl.PAUSING }
                // Merely requesting Pause cannot claim the decoder has yielded yet.
                ui.onNodeWithText("Pausing…").assertIsDisplayed()
                release[0].countDown()
                ui.waitUntil(12_000) { vm.state.value.jobControl == StudioJobControl.PAUSED }
                ui.onNodeWithText("Paused").assertIsDisplayed()
                assertFalse("Advanced to the next cue while paused", entered[1].await(600, java.util.concurrent.TimeUnit.MILLISECONDS))
                ui.onNodeWithText("Resume").performClick()
                assertTrue("Resume did not let the second cue run", entered[1].await(12, java.util.concurrent.TimeUnit.SECONDS))
                ui.onNodeWithText("Pause").performClick()
                ui.waitUntil(12_000) { vm.state.value.jobControl == StudioJobControl.PAUSING }
                release[1].countDown()
                ui.waitUntil(12_000) { vm.state.value.jobControl == StudioJobControl.PAUSED }
                // Stop while the worker is actually blocked; it must wake without publishing a partial pair.
                ui.onNodeWithText("Stop").performClick()
                ui.waitUntil(12_000) { !vm.state.value.running }
                idle(vm)
                assertEquals(2, calls.get())
                assertTrue(vm.state.value.info.orEmpty().contains("cancelled", ignoreCase = true))
                assertEquals(ja, disk.loadCues(p.id))
                assertEquals(previous, disk.loadEnglish(p.id))
                assertArrayEquals(raw, requireNotNull(disk.rawJapaneseSrt(p.id)).readBytes())
                android.util.Log.i("StudioTransferQA", "Translation worker: requested/acknowledged pause, no next cue, resume entered cue 2, stop from an acknowledged second pause preserved both tracks and raw.")
            }
        } finally { release.forEach { it.countDown() } }
    }

    @Test fun androidTranslationValidationAcceptsPlainJapaneseAndRejectsAssStyleBeforeInference() {
        val old = """(?i)</?(?:font|[bius])(?:\s[^<>]*)?>|\{\\[^{}]+}"""
        val cause=runCatching { java.util.regex.Pattern.compile(old) }.exceptionOrNull()
        assertTrue("The pinned pre-fix expression must fail on Android ICU",cause is java.util.regex.PatternSyntaxException)
        var calls=0
        val plain=StudioTranslation.translateCues(listOf(Cue(11,207,"朝です。","0010")),0){
            calls++; "It is morning.".toByteArray()
        }
        assertEquals(Cue(11,207,"It is morning.","0010"),plain.single())
        val invalid = runCatching {
            StudioTranslation.translateCues(listOf(Cue(11,207,"{\\i1}朝です。")),0){
                calls++; "Unexpected.".toByteArray()
            }
        }.exceptionOrNull()
        assertTrue(invalid?.message,invalid is StudioTranslation.Failure && invalid.message.orEmpty().contains("Styled"))
        assertEquals(1,calls)
    }
}
