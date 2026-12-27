package com.studiosubtitle

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Real activity, default project worker, recognition loop/byte parser and pause gate.
 * Only the native detector/decoder replies and two model data descriptors are staged. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class PipelineLiveCueJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val disk get() = StudioStore(app)
    private val project = StudioProject("pipeline-neutral", "", "Morning QA.wav", 0, StudioMode.AUDIO, "neutral-eight", 1)
    private var seededTracks: Map<String,List<Byte>> = emptyMap()
    private val first = "朝の光。"
    private val second = "窓が開いた。"
    private val third = "風が入る。"
    private val existingJa = listOf(Cue(140, 550, "前の編集。", "078"))
    private val existingEn = StudioEnglishTrack(studioCueFingerprint(existingJa), "previous", 0,
        listOf(Cue(140, 550, "Earlier edit.", "078")))
    private fun await(label: String, timeout: Long = 15_000, ready: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (!ready()) {
            if (SystemClock.elapsedRealtime() >= end) throw AssertionError("Did not observe $label; stage=${vm.state.value.stage}, error=${vm.state.value.error}")
            SystemClock.sleep(40)
        }
    }
    private fun visible(label: String) {
        val nodes = ui.onAllNodesWithText(label)
        await("visible on current screen: $label", 7_000) { nodes.fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText(label).assertIsDisplayed()
    }
    private fun tap(label: String) = ui.onNodeWithText(label).performClick()
    private fun gate(i: Int) = File(disk.models, StudioModels.speech.name + ".allow" + i)
    private fun release(i: Int) { gate(i).writeText("go") }
    private fun stage(i: Int, total: Int) {
        await("recognition group $i with $total completed lines") {
            val s = vm.state.value
            s.running && s.stage.contains("Chunk $i/3") && s.liveTranscript?.total == total
        }
    }
    private fun data(): Map<String,List<Byte>> = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter { it.name.startsWith(project.id + ".") && !it.name.endsWith(".json") }
        .associate { it.name to it.readBytes().toList() }
    private fun journey(saved: Boolean, stagedStops: Boolean = true, onlyNonverbal: Boolean = false, body: () -> Unit) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("pipelineFixture") == "staged-jni")
        assertEquals("x86_64", Build.SUPPORTED_ABIS.first())
        assertTrue(disk.projects().isEmpty())
        for ((key, m) in listOf("speech" to StudioModels.speech, "vad" to StudioModels.vad)) {
            assertEquals("https://fixture.invalid/$key",m.url)
            assertEquals(m.name.length.toLong(),m.bytes)
            val target = File(disk.models,m.name)
            assertFalse(target.exists())
            target.writeText(m.name)
        }
        // Valid eight-second local 16 kHz mono PCM checkpoint; nobody's recording.
        val n = 8 * 16000
        val wav = ByteBuffer.allocate(44 + 2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
        // Different valid, neutral input selects the all-lone decoder fixture without consulting a model path.
        if (onlyNonverbal) for (i in 0 until n) wav[44 + 2*i] = 1
        val source = File(app.cacheDir,project.title).apply { writeBytes(wav) }
        val p = project.copy(uri = Uri.fromFile(source).toString())
        disk.save(p); disk.audioFile(p).writeBytes(wav)
        if (saved) {
            disk.saveRawJapanese(p.id, listOf(Cue(80, 600, "元の字幕。")))
            disk.saveCues(p.id, existingJa, true); disk.saveEnglish(p.id, existingEn)
            seededTracks = data()
        }
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                await("fixture project and verified-size model placeholders") {
                    vm.state.value.projects.any { it.id == p.id } && vm.state.value.modelsReady
                }
                ui.onNodeWithContentDescription("Open latest project").performClick()
                await("the ordinary project screen") { vm.state.value.active == p && !vm.state.value.running }
                if (saved) {
                    ui.onNodeWithContentDescription("Project tools").performClick()
                    tap("Transcribe again"); tap("Run again")
                } else ui.onNodeWithText("Transcribe saved audio").performScrollTo().performClick()
                if (stagedStops) {
                    stage(1, 0)
                    tap("Pipeline"); visible("STUDIO SUBTITLE / SETTINGS")
                }
                body()
            } finally {
                // Never leave a held test response running on assertion failure.
                if (stagedStops) (1..3).forEach(::release)
            }
        }
    }

    @Test fun ordinaryTranscriptionPreservesRawAndTimesOnlySpokenTokens() = timedProject(false)

    @Test fun timedQuotedDialogueAndOriginalSegmentsExportThroughFiles() = timedProject(true)

    private fun timedProject(exportToFiles: Boolean) = journey(false, stagedStops = false) {
        // Real project worker. Only the three native VAD/ASR responses and model data are staged.
        await("durably published project result", 25_000) { !vm.state.value.running &&
            (disk.rawJapaneseSrt(project.id) != null || vm.state.value.error != null) }
        assertNull(vm.state.value.error)
        val raw = requireNotNull(disk.rawJapaneseSrt(project.id)).readBytes()
        val expectedRaw = listOf(Cue(900,1560,"「風。」『雨？』"), Cue(2900,3550,"朝。昼！夕"), Cue(4900,5580,"値3.5．次"))
        assertArrayEquals("Raw segment text, offsets and spacing are independent of display timing",
            Subtitle.srt(expectedRaw, preserveRecognizerSpacing = true).toByteArray(),raw)
        val expected = listOf(Cue(1000,1120,"「風。」"), Cue(1280,1420,"『雨？』"),
            Cue(3000,3150,"朝。\n昼！"), Cue(3220,3370,"夕"), Cue(4910,5570,"値3.5．次"))
        val actual = disk.loadCues(project.id)
        Log.i("StudioSpokenQA","Ordinary project: raw segments=3; expected display cues=$expected; actual=$actual")
        assertEquals("Display geometry and quote ownership from pinned WhisperJAV",expected,actual)
        assertEquals(expected,StudioStore(app).loadCues(project.id))
        assertArrayEquals(raw,requireNotNull(StudioStore(app).rawJapaneseSrt(project.id)).readBytes())
        assertNull(disk.loadEnglish(project.id))
        if (exportToFiles) {
            // A new boundary: independently specified provider bytes, not just app-private project files.
            val displayBytes = ("1\n00:00:01,000 --> 00:00:01,120\n「風。」\n\n" +
                "2\n00:00:01,280 --> 00:00:01,420\n『雨？』\n\n" +
                "3\n00:00:03,000 --> 00:00:03,150\n朝。\n昼！\n\n" +
                "4\n00:00:03,220 --> 00:00:03,370\n夕\n\n" +
                "5\n00:00:04,910 --> 00:00:05,570\n値3.5．次\n").toByteArray()
            val rawBytes = ("1\n00:00:00,900 --> 00:00:01,560\n「風。」『雨？』\n\n" +
                "2\n00:00:02,900 --> 00:00:03,550\n朝。昼！夕\n\n" +
                "3\n00:00:04,900 --> 00:00:05,580\n値3.5．次\n").toByteArray()
            val files = StudioRealFilesQa(ins)
            ui.onNode(hasText("Export") and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab))
                .assertIsEnabled().performClick()
            fun save(label:String, name:String, done:String, bytes:ByteArray, rows:List<Cue>):Uri {
                val action = hasText(label) and hasClickAction()
                return files.readback(label,name,bytes,rows.mapIndexed { i,c -> c.copy(sourceId=(i+1).toString()) },
                    tap={
                        ui.onNode(action).performScrollTo()
                        await("enabled "+label) { ui.onAllNodes(action and isEnabled()).fetchSemanticsNodes().size==1 }
                        ui.onNode(action).assertIsDisplayed().assertIsEnabled().performTouchInput { click(center) }
                    }, awaitAppWrite={
                        await("provider write for "+label) { !vm.state.value.running &&
                            (vm.state.value.info==done || vm.state.value.error!=null) }
                        assertNull(vm.state.value.error,vm.state.value.error)
                        assertEquals(done,vm.state.value.info); assertEquals(project.id,vm.state.value.active?.id)
                    })
            }
            val displayUri = save("Save file","Morning QA.ja.srt","SRT exported.",displayBytes,expected)
            val rawUri = save("Save Raw Japanese SRT","Morning QA.raw.ja.srt","Raw Japanese SRT saved.",rawBytes,expectedRaw)
            assertNotEquals(displayUri,rawUri)
            assertArrayEquals(displayBytes,files.read(displayUri)); assertArrayEquals(rawBytes,files.read(rawUri))
            val after = StudioStore(app)
            assertEquals(expected,after.loadCues(project.id))
            assertArrayEquals(rawBytes,requireNotNull(after.rawJapaneseSrt(project.id)).readBytes())
            assertNull(after.loadEnglish(project.id)); assertFalse(vm.state.value.downloading)
            Log.i("StudioSpokenQA","SPOKEN-FILES COMPLETE: two distinct provider documents re-read; five timed display cues with both quoted lines, three separate raw records; project unchanged.")
        }
    }

    @Test fun ordinaryTranscriptionMergesCloseRepeatsButKeepsTheRawSixSegments() = journey(false, stagedStops = false) {
        // Neutral six-region VAD + packet responses. The app owns grouping, cue creation and the project commit.
        await("saved ordinary result after all six regions", 25_000) { !vm.state.value.running &&
            (disk.rawJapaneseSrt(project.id) != null || vm.state.value.error != null) }
        assertNull(vm.state.value.error)
        val a = "駅に着いた。"
        val b = "次は港です。"
        val starts = listOf(900L, 2000L, 3100L, 4200L, 5300L, 6400L)
        val originals = starts.mapIndexed { i, at -> Cue(at, at+680, if (i < 3) a else b) }
        val rawBytes = Subtitle.srt(originals, preserveRecognizerSpacing = true).toByteArray()
        val reopened = StudioStore(app)
        assertArrayEquals("Six independent original model segments survive",
            rawBytes,requireNotNull(reopened.rawJapaneseSrt(project.id)).readBytes())
        val expected = listOf(Cue(950,3700,a), Cue(4250,4800,b), Cue(5350,5900,b), Cue(6500,7000,b))
        val actual = reopened.loadCues(project.id)
        Log.i("StudioSpokenQA","Six raw segments; 550/550 ms run, second run has 550/600 ms. Expected=$expected, saved=$actual")
        assertEquals("Only the first three are a consecutive duplicate run in the pinned cleanup",expected,actual)
        assertEquals(expected,vm.state.value.cues)
        assertNull(reopened.loadEnglish(project.id))
    }

    @Test fun ordinaryTranscriptCleansWithinCueLoopsAfterCrossGroupMerge() = journey(false, stagedStops = false) {
        await("saved ordinary transcript", 25_000) { !vm.state.value.running &&
            (disk.rawJapaneseSrt(project.id) != null || vm.state.value.error != null) }
        assertNull(vm.state.value.error)
        val repeated = "港、港、港、駅"
        val short = "港、駅"
        val dialogue = "すみません、佐藤さん"
        val inputs = listOf(repeated,repeated,repeated,short,short,dialogue)
        val starts = listOf(900L,2000L,3100L,4200L,5300L,6400L)
        val raw = starts.mapIndexed { i, a -> Cue(a,a + 680,inputs[i]) }
        val reopened = StudioStore(app)
        assertArrayEquals("Raw contains all six model segments without text cleaning",
            Subtitle.srt(raw, preserveRecognizerSpacing = true).toByteArray(),
            requireNotNull(reopened.rawJapaneseSrt(project.id)).readBytes())
        val expected = listOf(Cue(950,3700,short),Cue(4250,4800,short),Cue(5350,5900,short),Cue(6450,7000,dialogue))
        val actual = reopened.loadCues(project.id)
        Log.i("StudioSpokenQA","Six original records verified; saved display: $actual")
        assertEquals("Within-line repetitions are cleaned after (not before) grouping; dialogue stays",expected,actual)
        assertEquals(expected,vm.state.value.cues)
        assertNull(reopened.loadEnglish(project.id))
    }

    private val mixedLoneInput = listOf("切。", "切、切、切、", "切符。", "はいはい。", "はい、佐藤さん", "すみません、佐藤さん")
    private val onlyLoneInput = listOf("切。", "切、切、切、", "ふっ。", "切。", "切、切、切、", "ふっ。")
    private fun originalPackets(labels: List<String>) = Subtitle.srt(labels.mapIndexed { index, text ->
        val start = 900L + index * 1100L
        Cue(start, start + 680, text)
    }, preserveRecognizerSpacing = true).toByteArray()

    @Test fun ordinaryLoneCuesPreserveNearbyDialogueAndRaw() = journey(false, stagedStops = false) {
        await("saved ordinary result from mixed lone-token packets", 25_000) {
            !vm.state.value.running && (disk.rawJapaneseSrt(project.id) != null || vm.state.value.error != null)
        }
        assertNull(vm.state.value.error)
        val reopened = StudioStore(app)
        assertArrayEquals(originalPackets(mixedLoneInput), requireNotNull(reopened.rawJapaneseSrt(project.id)).readBytes())
        val expected = listOf(Cue(3150,3510,"切符。"), Cue(4250,4690,"はいはい。"),
            Cue(5350,5900,"はい、佐藤さん"), Cue(6450,7000,"すみません、佐藤さん"))
        val actual = reopened.loadCues(project.id)
        Log.i("StudioSpokenQA","Six mixed raw records verified; saved display: $actual")
        assertEquals("Remove only whole lone-token cues after repetition; keep nearby dialogue and its times", expected, actual)
        assertEquals(expected, vm.state.value.cues)
        assertNull(reopened.loadEnglish(project.id))
    }

    @Test fun ordinaryLoneOnlyFirstResultKeepsRaw() = journey(false, stagedStops = false, onlyNonverbal = true) {
        await("first raw-only subtitle result",25_000) {
            !vm.state.value.running && (disk.rawJapaneseSrt(project.id) != null || vm.state.value.error != null)
        }
        assertNull(vm.state.value.error)
        val reopened = StudioStore(app)
        assertArrayEquals(originalPackets(onlyLoneInput), requireNotNull(reopened.rawJapaneseSrt(project.id)).readBytes())
        assertTrue("No editable cues remain", reopened.loadCues(project.id).isEmpty())
        assertTrue(vm.state.value.hasRawJapanese)
        assertTrue(vm.state.value.info.orEmpty().contains("Raw Japanese SRT is available"))
        Log.i("StudioSpokenQA","Filtered first transcription: empty editable track, six exact raw records available.")
    }

    @Test fun ordinaryLoneOnlyRerunKeepsEarlierProject() = journey(true, stagedStops = false, onlyNonverbal = true) {
        await("existing result retained",25_000) { !vm.state.value.running && (vm.state.value.error != null || vm.state.value.info != null) }
        assertTrue("Warn that existing work was preserved: " + vm.state.value.error,
            vm.state.value.error.orEmpty().contains("No Japanese lines remained after cleanup. Your saved subtitles were kept."))
        val reopened = StudioStore(app)
        assertEquals(existingJa, reopened.loadCues(project.id))
        assertEquals(existingEn, reopened.loadEnglish(project.id))
        assertTrue(seededTracks.size >= 3)
        assertEquals("Prior raw SRT, cue JSON and English file bytes", seededTracks, data())
        assertArrayEquals(Subtitle.srt(listOf(Cue(80,600,"元の字幕。")), preserveRecognizerSpacing = true).toByteArray(),
            requireNotNull(reopened.rawJapaneseSrt(project.id)).readBytes())
        Log.i("StudioSpokenQA","All-filtered rerun retained the earlier raw track, edited cue/ID and English translation.")
    }

    @Test fun ordinaryPipelineStreamsBeforeFinishAndCatchesUpAfterHome() = journey(false) {
        release(1); stage(2,1)
        Log.i("StudioLiveQA","Production first-pass callback has one cue; group 2 is gated, ordinary Pipeline selected.")
        visible(first); visible("00:00:01.000"); visible("1 recognized · first-pass preview, before cleanup")
        visible("33%"); ui.onNodeWithText(second).assertDoesNotExist()
        assertTrue(ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        fun away(): Boolean = ins.uiAutomation.rootInActiveWindow?.packageName?.toString()?.let { it != app.packageName } == true
        await("launcher foreground") { away() }
        release(2); stage(3,2)
        assertTrue("App returned to foreground before the second callback",away())
        app.startActivity(requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        await("app returned") { ins.uiAutomation.rootInActiveWindow?.packageName?.toString() == app.packageName }
        visible("STUDIO SUBTITLE / SETTINGS"); visible("2 recognized · first-pass preview, before cleanup")
        visible(second); visible(first); visible("00:00:03.000"); visible("66%")
        val top = ui.onNodeWithText(second).fetchSemanticsNode().boundsInRoot.top
        assertTrue("Newest cue must be above earlier cues", top < ui.onNodeWithText(first).fetchSemanticsNode().boundsInRoot.top)
        val shot = requireNotNull(ins.uiAutomation.takeScreenshot())
        File(app.cacheDir,"pipeline-live-neutral.png").outputStream().use { assertTrue(shot.compress(Bitmap.CompressFormat.PNG,100,it)) }
        shot.recycle()
        tap("Pause"); visible("Pausing…"); release(3)
        await("final response paused before it is published") { vm.state.value.jobControl == StudioJobControl.PAUSED }
        visible("Paused"); assertEquals(2, vm.state.value.liveTranscript?.total)
        ui.onNodeWithText(third).assertDoesNotExist()
        tap("Resume"); await("successful completion after Resume") { !vm.state.value.running }
        assertNull(vm.state.value.error); assertNull(vm.state.value.liveTranscript)
        ui.onNodeWithText("LIVE JAPANESE").assertDoesNotExist()
        val expected = listOf(Cue(1000,1300,first),Cue(3000,3300,second),Cue(5000,5300,third))
        assertEquals(expected,disk.loadCues(project.id))
        val raw = StudioSrtImport.parseProject(requireNotNull(disk.rawJapaneseSrt(project.id)).readBytes())
        assertEquals(expected,raw.map { it.copy(sourceId=null) })
        assertNull(disk.loadEnglish(project.id))
        assertFalse(vm.debugLogToCopy().contains(first))
        Log.i("StudioLiveQA","Observed Pipeline before finish: 1 cue / 33%, then 2 cues / 66% after Home; newest first with exact timestamps; Resume admitted the held third response; three final raw and edited cues, no stored preview.")
    }

    @Test fun pauseAndStopFromPipelineKeepPreviousRawJapaneseEditsAndEnglish() = journey(true) {
        visible("Waiting for the first recognized line…")
        val before = data()
        assertTrue("Need original, saved Japanese and English on disk", before.size >= 3)
        release(1); stage(2,1); visible(first)
        tap("Pause"); visible("Pausing…")
        release(2); await("acknowledged checkpoint pause") { vm.state.value.jobControl == StudioJobControl.PAUSED }
        visible("Paused"); visible(first); ui.onNodeWithText(second).assertDoesNotExist()
        assertEquals(1, vm.state.value.liveTranscript?.total)
        tap("Stop"); await("stopped from acknowledged pause") { !vm.state.value.running }
        assertTrue(vm.state.value.info.orEmpty().contains("cancelled",ignoreCase=true)); assertNull(vm.state.value.error)
        assertNull(vm.state.value.liveTranscript); ui.onNodeWithText("LIVE JAPANESE").assertDoesNotExist()
        assertEquals(before,data()); assertEquals(existingJa,disk.loadCues(project.id)); assertEquals(existingEn,disk.loadEnglish(project.id))
        assertFalse(vm.debugLogToCopy().contains(first))
        Log.i("StudioLiveQA","Stopped from acknowledged Pipeline pause: first cue was visible, second was not published; raw, edited Japanese and earlier English remained byte-identical.")
    }
}
