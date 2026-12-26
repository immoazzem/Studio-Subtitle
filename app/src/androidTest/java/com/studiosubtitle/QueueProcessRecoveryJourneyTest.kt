package com.studiosubtitle

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Process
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
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** CI kills the actual target process between these phases. No UI state or VM is reused.
 * Only the existing staged detector/decoder and their two descriptors are substituted. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class QueueProcessRecoveryJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private val disk get() = StudioStore(app)
    private val vm get() = app.studio
    private val mode get() = InstrumentationRegistry.getArguments().getString("recoveryCase")
    private val marker get() = File(app.cacheDir,"queue-death-evidence.json")
    private val ready get() = File(app.cacheDir,"queue-ready-to-stop")
    private val ja = listOf(Cue(100,500,"前の編集。","009"))
    private val en = StudioEnglishTrack(studioCueFingerprint(ja),"previous",0,listOf(Cue(100,500,"Earlier edit.","009")))
    private val decoded = listOf(Cue(1000,1300,"朝の光。"),Cue(3000,3300,"窓が開いた。"),Cue(5000,5300,"風が入る。"))
    private fun hash(b:ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun wav(): ByteArray {
        val n=8*16000
        return ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
    }
    private fun guard() {
        assumeTrue(mode in setOf("missing","replaced","original","saved"))
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first()); assertEquals(35,Build.VERSION.SDK_INT)
        for ((k,m) in listOf("speech" to StudioModels.speech, "vad" to StudioModels.vad)) {
            assertEquals("https://fixture.invalid/"+k,m.url); assertEquals(m.name.length.toLong(),m.bytes)
        }
    }
    private fun await(what:String, until:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+25_000
        while(!until()) {
            if(SystemClock.elapsedRealtime()>=end) {
                val s=vm.state.value
                throw AssertionError("Timed out: "+what+"; running="+s.running+"; stage="+s.stage+
                    "; live="+s.liveTranscript?.total+"; queued="+vm.batchEntries.value.map{it.status}+
                    "; error="+s.error+"; queue error="+vm.batchEntries.value.singleOrNull()?.error)
            }
            SystemClock.sleep(30)
        }
    }
    private fun release(i:Int) { File(disk.models,StudioModels.speech.name+".allow"+i).writeText("go") }
    private fun show(label:String) = ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(label))
    private fun tap(label:String) { show(label); ui.onNodeWithText(label).assertIsDisplayed().performClick() }
    private fun tracks(id:String) = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter { it.name.startsWith(id+".") && !it.name.endsWith(".json") }
        .associate { it.name to hash(it.readBytes()) }
    private fun source(): Uri {
        // Controls must remain readable after force-stop. pm clear between disposable cases
        // can asynchronously revoke ownership of later MediaStore rows. Use a same-UID content URI,
        // not a new grant, for these intact-source controls. Never share this fixture URI.
        if (mode == "original" || mode == "saved") {
            val dir=File(app.cacheDir,"studio-subtitle-share/queue-qa").apply { check(isDirectory || mkdirs()) }
            val file=File(dir,"fixture.wav").apply { writeBytes(wav()) }
            return androidx.core.content.FileProvider.getUriForFile(app,app.packageName+".subtitle-share",file)
        }
        val r=app.contentResolver
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,"Queue recovery.wav");put(MediaStore.MediaColumns.MIME_TYPE,"audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Music/Studio QA fixture/");put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(r.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values))
        checkNotNull(r.openOutputStream(uri)).use{it.write(wav())}
        assertEquals(1,r.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null))
        return uri
    }

    @Test fun holdLiveJobForExternalForceStop() {
        guard()
        assertFalse(ready.exists())
        // pm clear is not a synchronization boundary for shared-volume fixture gates.
        for (i in 1..3) {
            val gate=File(disk.models,StudioModels.speech.name+".allow"+i)
            if(gate.exists()) assertTrue(gate.delete())
            assertFalse(gate.exists())
        }
        for (m in listOf(StudioModels.speech,StudioModels.vad)) File(disk.models,m.name).writeText(m.name)
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        val uri=source(); val saved=mode=="saved"
        val key=disk.fingerprint(uri); val track=StudioMedia.audioTracks(app,uri).single().index
        val id=hash((key+":"+track+":AUDIO").toByteArray())
        val p=StudioProject(id,uri.toString(),"Queue recovery.wav",track,StudioMode.AUDIO,key,1)
        if(saved) {
            disk.save(p); disk.audioFile(p).writeBytes(wav())
            disk.saveRawJapanese(id,listOf(Cue(20,400,"元の字幕。")));disk.saveCues(id,ja,true);disk.saveEnglish(id,en)
        } else {
            // Only fixture setup bypasses the picker. Run, Interrupted, Retry and Open are real UI.
            runBlocking { StudioQueueStore(app).enqueue(uri,p.title,StudioQueueMode.AUDIO) }
            assertFalse("Queue must prepare its own recovery WAV",disk.audioFile(p).exists())
        }
        val previous=tracks(id)
        assertEquals(if(saved) 3 else 0,previous.size)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("fixture model files listed"){vm.state.value.modelsReady}
            if(saved) {
                ui.onNodeWithContentDescription("Open latest project").performClick()
                await("saved project open"){vm.state.value.active?.id==id && !vm.state.value.running}
                ui.onNodeWithContentDescription("Project tools").performClick()
                ui.onNodeWithText("Transcribe again").performClick();ui.onNodeWithText("Run again").performClick()
            } else {
                ui.onNodeWithText("Queue").performClick();tap("Run queue")
            }
            release(1)
            await("group 2 held after first callback"){val s=vm.state.value
                s.running && s.stage.contains("Chunk 2/3") && s.liveTranscript?.total==1}
            assertEquals(decoded.first(),vm.state.value.liveTranscript?.recent?.single())
            if(!saved) {
                val e=vm.batchEntries.value.single()
                assertEquals(StudioQueueStatus.RUNNING,e.status);assertEquals(1,e.attempts);assertNull(e.projectId)
            }
            assertEquals(128000L,StudioMedia.wavSampleCount(disk.audioFile(p)))
            assertArrayEquals(wav(),disk.audioFile(p).readBytes());assertEquals(previous,tracks(id))
            marker.writeText(JSONObject().put("pid",Process.myPid()).put("id",id).put("uri",uri.toString())
                .put("tracks",JSONObject(previous)).put("audio",hash(disk.audioFile(p).readBytes())).toString())
            Log.i("StudioProcessQA","Verified first live cue, held second group and complete eight-second recovery WAV before external force-stop.")
            ready.writeText(Process.myPid().toString())
            // Deliberately never returns normally. Host must verify PID + marker, stop target and see it disappear.
            SystemClock.sleep(90_000);fail("Host did not force-stop the live process")
        }
    }

    @Test fun reopenAfterRealDeathAndUseOrdinaryControls() {
        guard()
        val record=JSONObject(marker.readText());assertNotEquals(record.getInt("pid"),Process.myPid())
        val id=record.getString("id");val uri=Uri.parse(record.getString("uri"))
        val p=disk.projects().single();assertEquals(id,p.id);assertEquals(uri.toString(),p.uri)
        val oldTracks=record.getJSONObject("tracks");val old=oldTracks.keys().asSequence().associateWith{oldTracks.getString(it)}
        val audio=disk.audioFile(p)
        assertEquals(record.getString("audio"),hash(audio.readBytes()));assertEquals(old,tracks(id))
        assertArrayEquals(wav(),checkNotNull(app.contentResolver.openInputStream(uri)).use{it.readBytes()})
        try {
            when(mode) {
                "missing" -> {
                    assertEquals(1,app.contentResolver.delete(uri,null,null))
                    assertTrue("Fixture's source must really be unavailable",runCatching{app.contentResolver.openInputStream(uri)?.use{it.read()}}.getOrNull()==null)
                }
                "original","replaced" -> {
                    // Simulate an evicted/incomplete private audio copy: a RIFF prefix is not a valid WAV.
                    audio.writeBytes(wav().copyOf(44));assertTrue(runCatching{StudioMedia.wavSampleCount(audio)}.isFailure)
                    if(mode=="replaced") {
                        val changed=wav().apply{this[80]=67}
                        checkNotNull(app.contentResolver.openOutputStream(uri,"wt")).use{it.write(changed)}
                        assertNotEquals("Different media at the same URI",p.fingerprint,disk.fingerprint(uri))
                    } else assertEquals("Same source revision",p.fingerprint,disk.fingerprint(uri))
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                await("fresh launch models and saved project"){vm.state.value.modelsReady && vm.state.value.projects.any{it.id==id}}
                assertFalse(vm.state.value.running);assertNull(vm.state.value.liveTranscript)
                if(mode=="saved") {
                    ui.onNodeWithContentDescription("Open latest project").performClick()
                    await("reopen edited project"){vm.state.value.active?.id==id && !vm.state.value.running}
                    ui.onNodeWithContentDescription("Project tools").assertExists()
                    assertEquals(ja,vm.state.value.cues);assertEquals(en,vm.state.value.englishTrack);assertFalse(vm.state.value.englishStale)
                    assertEquals(3,old.size);assertEquals(old,tracks(id));assertArrayEquals(wav(),audio.readBytes())
                    Log.i("StudioProcessQA","An ordinary Studio rerun killed mid-decode reopened with original SRT, edits, English and audio unchanged.")
                } else {
                    ui.onNodeWithText("Queue").performClick()
                    val interrupted=vm.batchEntries.value.single()
                    assertEquals(StudioQueueStatus.INTERRUPTED,interrupted.status);assertEquals(1,interrupted.attempts);assertNull(interrupted.projectId)
                    show("Interrupted");ui.onNodeWithText("Interrupted").assertIsDisplayed()
                    ui.onNodeWithText("Open subtitles").assertDoesNotExist()
                    tap("Retry");await("same item requeued"){vm.batchEntries.value.single().status==StudioQueueStatus.QUEUED}
                    release(2);release(3)
                    tap("Run queue")
                    await("attempt 2 really finished"){val e=vm.batchEntries.value.single()
                        e.attempts==2 && e.status in setOf(StudioQueueStatus.COMPLETE,StudioQueueStatus.FAILED) && !vm.state.value.running}
                    val e=vm.batchEntries.value.single();assertEquals(interrupted.id,e.id)
                    if(mode=="replaced") {
                        assertEquals("Retry must not transcribe different media at the same URI",StudioQueueStatus.FAILED,e.status)
                        assertNull(e.projectId);assertTrue(e.error.orEmpty().contains("changed",ignoreCase=true))
                        assertTrue(tracks(id).isEmpty());assertEquals(listOf(id),disk.projects().map{it.id})
                        show("Retry");ui.onNodeWithText("Open subtitles").assertDoesNotExist()
                        assertFalse(vm.state.value.jobTrace.any{it.label.contains("Chunk")})
                        Log.i("StudioProcessQA","Changed source and invalid checkpoint: retry failed before decoding; no second project, tracks or false completion.")
                    } else {
                        assertEquals("Retry must recover the original item without publishing a partial result",StudioQueueStatus.COMPLETE,e.status)
                        assertEquals(id,e.projectId);assertEquals(listOf(id),disk.projects().map{it.id})
                        assertArrayEquals(wav(),audio.readBytes());assertEquals(decoded,disk.loadCues(id))
                        val raw=StudioSrtImport.parseProject(checkNotNull(disk.rawJapaneseSrt(id)).readBytes())
                        assertEquals(decoded,raw.map{it.copy(sourceId=null)});assertNull(disk.loadEnglish(id))
                        tap("Open subtitles");await("open the recovered project"){vm.state.value.active?.id==id && !vm.state.value.running}
                        ui.onNodeWithContentDescription("Project tools").assertExists();assertEquals(decoded,vm.state.value.cues)
                        Log.i("StudioProcessQA",if(mode=="missing") "Deleted source: explicit retry used the complete private WAV; attempt two opened the same project with exactly three staged cues." else "Intact source: explicit retry rebuilt the invalid WAV; attempt two opened the same project with exactly three staged cues.")
                    }
                }
            }
        } finally { if(mode!="missing") app.contentResolver.delete(uri,null,null) }
    }
}
