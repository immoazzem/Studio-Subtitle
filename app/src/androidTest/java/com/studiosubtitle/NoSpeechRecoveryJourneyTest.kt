package com.studiosubtitle

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The release media worker and real FireRed native detector see three seconds of digital silence.
 * Only the ASR descriptor is replaced; the speech control verifies that the placeholder cannot decode. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NoSpeechRecoveryJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private val disk get() = StudioStore(app)
    private val vm get() = app.studio
    private val keptJa = listOf(Cue(200,800,"前の編集。","078"))
    private val keptEn = StudioEnglishTrack(studioCueFingerprint(keptJa),"previous",0,
        listOf(Cue(200,800,"Earlier edit.","078")))
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun wav(): ByteArray {
        val n=3*16000
        return ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
    }
    private fun fixtures() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("noSpeechFixture") == "real-firered")
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        val vad=StudioModels.vad; val speech=StudioModels.speech
        assertEquals(2357952L,vad.bytes)
        assertEquals("https://fixture.invalid/speech",speech.url)
        assertEquals(speech.name.length.toLong(),speech.bytes)
        val real = File(app.cacheDir,"recovery-vad.gguf")
        assertEquals(vad.bytes,real.length())
        assertEquals(vad.sha,hash(real.readBytes()))
        real.copyTo(File(disk.models,vad.name))
        File(disk.models,speech.name).writeText(speech.name)
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
    }
    private fun snapshot(p: StudioProject) = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter { it.name.startsWith(p.id+".") && !it.name.endsWith(".json") }
        .associate { it.name to hash(it.readBytes()) }
    private fun project(w: ByteArray = wav()): StudioProject {
        val file=File(app.cacheDir,"Quiet.wav").apply { writeBytes(w) }
        val p=StudioProject("quiet-project",Uri.fromFile(file).toString(),"Quiet.wav",0,StudioMode.AUDIO,"quiet-fixture",1L)
        disk.save(p); disk.audioFile(p).writeBytes(w)
        assertEquals((w.size - 44L) / 2,StudioMedia.wavSampleCount(disk.audioFile(p)))
        return p
    }
    private fun await(label:String, ready:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+30_000
        while(!ready()) {
            if(SystemClock.elapsedRealtime()>=until) throw AssertionError("Timed out: "+label)
            SystemClock.sleep(30)
        }
    }
    private fun open(p: StudioProject) {
        await("model and project listed") { vm.state.value.modelsReady && vm.state.value.projects.any{it.id==p.id} }
        ui.onNodeWithContentDescription("Open latest project").performClick()
        await("normal project open") { vm.state.value.active?.id==p.id && !vm.state.value.running }
    }
    private fun run(label:String, scroll:Boolean=false) {
        val previous=vm.state.value.jobStartedMs
        val action=ui.onNodeWithText(label)
        if(scroll) action.performScrollTo()
        action.performClick()
        await("media task started and finished") {
            vm.state.value.jobStartedMs>previous && !vm.state.value.running
        }
    }
    private fun detectorOnly() {
        val trace=vm.state.value.jobTrace.map{it.label}
        assertTrue("The normal speech detector must actually run",trace.any{it.startsWith("Detecting speech")})
        assertFalse("This fixture cannot decode speech",trace.any{it.startsWith("Loading Whisper") || it.startsWith("Transcribing Japanese")})
        assertNull(vm.state.value.liveTranscript)
    }
    private fun savedRerun(edited: Boolean) {
        fixtures()
        val p=project()
        disk.saveRawJapanese(p.id,listOf(Cue(100,600,"元の字幕。")))
        disk.saveCues(p.id,if(edited) keptJa else emptyList(),true)
        if(edited) disk.saveEnglish(p.id,keptEn)
        val before=snapshot(p)
        assertEquals(if(edited) 3 else 2,before.size)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(p)
            ui.onNodeWithContentDescription("Project tools").performClick()
            ui.onNodeWithText("Transcribe again").performClick()
            run("Run again"); detectorOnly()
            assertEquals("An empty rerun changed saved track files",before,snapshot(p))
            assertArrayEquals(wav(),disk.audioFile(p).readBytes())
            assertEquals(if(edited) keptJa else emptyList<Cue>(),vm.state.value.cues)
            assertTrue(vm.state.value.savedCues); assertTrue(vm.state.value.hasRawJapanese)
            assertEquals(if(edited) keptEn else null,disk.loadEnglish(p.id))
            assertFalse(vm.state.value.englishStale)
            assertTrue("Rerun must explain what was kept",vm.state.value.error.orEmpty().contains("Your saved subtitles were kept."))
            ui.onNodeWithContentDescription("Project tools").assertExists()
            Log.i("StudioRecoveryQA",if(edited) "Actual detector: edited Japanese, original and English were kept byte-identical." else "Actual detector: raw-only original was kept byte-identical.")
        }
    }
    @Test fun emptyRerunKeepsEditedJapaneseRawAndEnglish() = savedRerun(true)
    @Test fun emptyRerunKeepsRawOnlyOriginal() = savedRerun(false)
    @Test fun emptyFirstRunOffersSameAudioAgainWithoutPhantomCues() {
        fixtures(); val p=project()
        ActivityScenario.launch(MainActivity::class.java).use {
            open(p)
            repeat(2) {
                run("Transcribe saved audio",true); detectorOnly()
                assertTrue("A first run with no speech published empty track files",snapshot(p).isEmpty())
                assertFalse(disk.hasCues(p.id)); assertFalse(vm.state.value.savedCues); assertFalse(vm.state.value.hasRawJapanese)
                assertNull(disk.loadEnglish(p.id)); assertArrayEquals(wav(),disk.audioFile(p).readBytes())
                assertTrue(vm.state.value.error.orEmpty().contains("No Japanese lines were recognized."))
                ui.onNodeWithText("Transcribe saved audio").assertExists()
            }
            Log.i("StudioRecoveryQA","Two actual no-speech runs left the recovery audio and retry action, with zero subtitle files.")
        }
    }
    @Test fun actualSpeechReachesUnavailableAsrAndKeepsSavedTracks() {
        fixtures()
        val source=File(app.cacheDir,"permitted-neutral.wav")
        assertEquals(144000L,StudioMedia.wavSampleCount(source))
        val p=project(source.readBytes())
        disk.saveRawJapanese(p.id,listOf(Cue(100,600,"元の字幕。")))
        disk.saveCues(p.id,keptJa,true);disk.saveEnglish(p.id,keptEn)
        val before=snapshot(p);assertEquals(3,before.size)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(p)
            ui.onNodeWithContentDescription("Project tools").performClick()
            ui.onNodeWithText("Transcribe again").performClick()
            run("Run again")
            val trace=vm.state.value.jobTrace.map{it.label}
            assertTrue(trace.any{it.startsWith("Detecting speech")})
            assertTrue("Real detector must distinguish this permitted speech from silence",
                trace.any{it.startsWith("Loading Whisper")})
            assertTrue(vm.state.value.error.orEmpty().contains("open the selected Whisper-family model"))
            assertNull(vm.state.value.liveTranscript);assertEquals(before,snapshot(p))
            assertEquals(keptJa,disk.loadCues(p.id));assertEquals(keptEn,disk.loadEnglish(p.id))
            Log.i("StudioRecoveryQA","Permitted nine-second speech reached ASR load, failed closed on the QA placeholder, and kept all saved tracks.")
        }
    }
    @Test fun legacyEmptyCheckpointInQueueReallyRetriesInsteadOfClaimingComplete() {
        fixtures()
        val resolver=app.contentResolver; val name="Queue silence.wav"; val bytes=wav()
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,"audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Music/Studio QA fixture/");put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use{it.write(bytes)}
            resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
            val track=StudioMedia.audioTracks(app,uri).single()
            val key=disk.fingerprint(uri);val id=hash((key+":"+track.index+":AUDIO").toByteArray())
            val p=StudioProject(id,uri.toString(),name,track.index,StudioMode.AUDIO,key,1)
            // Seed an old-version saved [] and zero-byte raw SRT; no personal media or cross-app grants.
            disk.save(p);disk.saveCues(id,emptyList(),true);disk.saveRawJapanese(id,emptyList());disk.audioFile(p).writeBytes(bytes)
            val before=snapshot(p);assertEquals(2,before.size)
            // Restored queue entry, as on a cold app launch. Run/Retry/Open use ordinary UI controls.
            val entry=runBlocking { StudioQueueStore(app).enqueue(uri,name,StudioQueueMode.AUDIO) }
            ActivityScenario.launch(MainActivity::class.java).use {
                open(p)
                assertFalse("An old empty cue marker must not open a blank editor",vm.state.value.savedCues)
                ui.onNodeWithText("Transcribe saved audio").assertExists()
                ui.onNodeWithText("Queue").performClick()
                for(attempt in 1..2) {
                    ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Run queue"))
                    run("Run queue")
                    val e=vm.batchEntries.value.single { it.id==entry.id }
                    assertEquals("No output is retryable, not complete",StudioQueueStatus.FAILED,e.status)
                    assertEquals(attempt,e.attempts);assertNull(e.projectId)
                    assertTrue(e.error.orEmpty().contains("No Japanese lines were recognized."));detectorOnly()
                    ui.onNodeWithText("Open subtitles").assertDoesNotExist()
                    ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Retry"))
                    val retry=ui.onNodeWithText("Retry");retry.assertIsDisplayed()
                    if(attempt==1) { retry.performClick();await("queued for retry"){vm.batchEntries.value.single().status==StudioQueueStatus.QUEUED} }
                }
                assertEquals(before,snapshot(p));assertArrayEquals(bytes,disk.audioFile(p).readBytes())
                Log.i("StudioRecoveryQA","Legacy empty markers reopened without a blank editor; Queue Run and Retry both used the actual detector and offered Retry, never Open subtitles.")
            }
        } finally { resolver.delete(uri,null,null) }
    }
}
