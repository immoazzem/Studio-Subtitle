package com.studiosubtitle

import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.content.FileProvider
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

/** Host force-stops the real process after the selected durable step in the isolated build. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MediaResultCommitJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StudioApplication
    private val disk get() = StudioStore(app)
    private val vm get() = app.studio
    private val case get() = InstrumentationRegistry.getArguments().getString("recoveryCase").orEmpty()
    private val queued get() = case.startsWith("queue")
    private val point get() = case.substringAfter('-')
    private fun fixture(name:String) = File(app.cacheDir,"commit-qa-"+name)
    private val oldEdit = listOf(Cue(100,500,"前の編集。","009"))
    private val oldRaw = listOf(Cue(20,400,"元の字幕。"))
    private val english = StudioEnglishTrack(studioCueFingerprint(oldEdit),"previous",0,listOf(Cue(100,500,"Earlier edit.","009")))
    private val decoded = listOf(Cue(1000,1300,"朝の光。"),Cue(3000,3300,"窓が開いた。"),Cue(5000,5300,"風が入る。"))
    private fun hash(b:ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun wav():ByteArray {
        val n=8*16000
        return ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
    }
    private fun guard() {
        assumeTrue(case in setOf("queue-before","queue-after","rerun-before","rerun-after"))
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first());assertEquals(35,Build.VERSION.SDK_INT)
        for ((name,model) in listOf("speech" to StudioModels.speech,"vad" to StudioModels.vad))
            assertEquals("https://fixture.invalid/"+name,model.url)
    }
    private fun await(label:String, predicate:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+40_000
        while(!predicate()) {
            if(SystemClock.elapsedRealtime()>end) fail("Timed out: "+label+"; stage="+vm.state.value.stage+
                "; error="+vm.state.value.error+"; queue="+vm.batchEntries.value.map{it.status to it.error})
            SystemClock.sleep(40)
        }
    }
    private fun tap(label:String) {
        ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText(label))
        ui.onNodeWithText(label).assertIsDisplayed().performClick()
    }
    private fun openLatest(id:String) {
        ui.onNodeWithContentDescription("Open latest project").performClick()
        await("project open"){vm.state.value.active?.id==id && !vm.state.value.running}
    }
    private fun rerun() {
        ui.onNodeWithContentDescription("Project tools").performClick()
        ui.onNodeWithText("Transcribe again").performClick()
        ui.onNodeWithText("Run again").performClick()
    }
    private fun gate(i:Int)=File(disk.models,StudioModels.speech.name+".allow"+i)
    private fun raw(id:String) = disk.rawJapaneseSrt(id)?.let {
        StudioSrtImport.parseProject(it.readBytes()).map{c->c.copy(sourceId=null)}
    }
    private fun enFile(id:String)=File(app.filesDir,"studio/projects/"+id+".en.cues")
    @Test fun holdCommitForHost() {
        guard()
        for(m in listOf(StudioModels.speech, StudioModels.vad)) File(disk.models,m.name).writeText(m.name)
        for(i in 1..3) gate(i).writeText("go")
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        val dir=File(app.cacheDir,"studio-subtitle-share/commit-qa").apply{check(isDirectory || mkdirs())}
        val source=File(dir,"fixture.wav").apply{writeBytes(wav())}
        val uri=FileProvider.getUriForFile(app,app.packageName+".subtitle-share",source)
        val key=disk.fingerprint(uri);val tr=StudioMedia.audioTracks(app,uri).single().index
        val id=hash((key+":"+tr+":AUDIO").toByteArray());val p=StudioProject(id,uri.toString(),"Fixture.wav",tr,StudioMode.AUDIO,key,1)
        val evidence=JSONObject().put("pid",Process.myPid()).put("id",id).put("source",key)
        if(queued) {
            val row=runBlocking{StudioQueueStore(app).enqueue(uri,p.title,StudioQueueMode.AUDIO)}
            evidence.put("row",row.id)
            assertFalse(disk.hasMediaResult(id));assertFalse(disk.audioFile(p).exists())
        } else {
            disk.save(p,true);disk.audioFile(p).writeBytes(wav())
            disk.saveCues(id,oldEdit,true);disk.saveRawJapanese(id,oldRaw);disk.saveEnglish(id,english)
            evidence.put("englishBytes",hash(enFile(id).readBytes()))
                .put("rawBytes",hash(checkNotNull(disk.rawJapaneseSrt(id)).readBytes()))
                .put("cueBytes",hash(File(app.filesDir,"studio/projects/"+id+".cues").readBytes()))
        }
        fixture("evidence").writeText(evidence.toString());fixture("request").writeText(point)
        ActivityScenario.launch(MainActivity::class.java).use {
            await("models"){vm.state.value.modelsReady}
            if(queued) {ui.onNodeWithText("Queue").performClick();tap("Run queue")}
            else {openLatest(id);rerun()}
            await("real worker reached "+point){fixture("witness").takeIf{it.isFile}?.readText()==point}
            assertEquals("Saving subtitles",vm.state.value.stage);assertTrue(vm.state.value.running)
            assertEquals(3,vm.state.value.liveTranscript?.total);assertArrayEquals(wav(),disk.audioFile(p).readBytes())
            if(queued) { val row=vm.batchEntries.value.single()
                assertEquals(StudioQueueStatus.RUNNING,row.status);assertNull(row.projectId)
                assertEquals(id,row.recoveryProjectId);assertEquals(1,row.attempts)
            }
            fixture("ready").writeText(Process.myPid().toString())
            SystemClock.sleep(90_000);fail("Host did not force-stop the witnessed worker")
        }
    }
    @Test fun reopenAndFinish() {
        guard()
        val evidence=JSONObject(fixture("evidence").readText())
        assertNotEquals(evidence.getInt("pid"),Process.myPid())
        assertEquals(point,fixture("witness").readText());assertTrue(fixture("request").delete())
        val id=evidence.getString("id");val p=disk.projects().single()
        assertEquals(id,p.id);assertEquals(evidence.getString("source"),p.fingerprint)
        assertArrayEquals(wav(),disk.audioFile(p).readBytes())
        if(point=="before" && queued) {
            assertFalse("An interrupted first save must not publish half a subtitle result",disk.hasMediaResult(id))
            assertFalse(disk.hasCues(id));assertNull(raw(id))
        } else if(point=="before") {
            assertEquals("Precommit crash must retain the previous edited revision",oldEdit,disk.loadCues(id))
            assertEquals(oldRaw,raw(id));assertEquals(evidence.getString("rawBytes"),hash(checkNotNull(disk.rawJapaneseSrt(id)).readBytes()))
            assertEquals(evidence.getString("cueBytes"),hash(File(app.filesDir,"studio/projects/"+id+".cues").readBytes()))
        } else {
            assertEquals(decoded,disk.loadCues(id));assertEquals(decoded,raw(id))
        }
        if(queued) assertNull(disk.loadEnglish(id)) else {
            assertEquals(english,disk.loadEnglish(id));assertEquals(evidence.getString("englishBytes"),hash(enFile(id).readBytes()))
            assertEquals(point=="before",english.matches(disk.loadCues(id)))
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            await("fresh process with models"){vm.state.value.modelsReady && vm.state.value.projects.any{it.id==id}}
            if(queued) {
                ui.onNodeWithText("Queue").performClick()
                val interrupted=vm.batchEntries.value.single()
                assertEquals(evidence.getString("row"),interrupted.id);assertEquals(StudioQueueStatus.INTERRUPTED,interrupted.status)
                assertEquals(1,interrupted.attempts);assertNull(interrupted.projectId);assertEquals(id,interrupted.recoveryProjectId)
                ui.onNodeWithText("Open subtitles").assertDoesNotExist()
                // A committed pair needs only its receipt. An erroneous second decode cannot finish.
                if(point=="after") for(i in 1..3) assertTrue(gate(i).delete())
                tap("Retry");await("retry requested"){vm.batchEntries.value.single().status==StudioQueueStatus.QUEUED}
                tap("Run queue");await("attempt two complete"){val e=vm.batchEntries.value.single()
                    e.attempts==2 && e.status==StudioQueueStatus.COMPLETE && !vm.state.value.running}
                val row=vm.batchEntries.value.single();assertEquals(interrupted.id,row.id);assertEquals(id,row.projectId)
                assertEquals(point=="before",vm.state.value.jobTrace.any{it.label.contains("Chunk")})
                tap("Open subtitles");await("queue opens same project"){vm.state.value.active?.id==id && !vm.state.value.running}
            } else {
                openLatest(id)
                assertEquals(english,vm.state.value.englishTrack)
                assertEquals(point=="after",vm.state.value.englishStale)
                if(point=="before") {
                    assertEquals(oldEdit,vm.state.value.cues);rerun()
                    await("successful explicit rerun"){!vm.state.value.running && vm.state.value.cues==decoded}
                }
            }
            ui.onNodeWithContentDescription("Project tools").assertExists()
            assertEquals(decoded,vm.state.value.cues);assertEquals(decoded,disk.loadCues(id));assertEquals(decoded,raw(id))
            if(!queued) {assertEquals(english,vm.state.value.englishTrack);assertTrue(vm.state.value.englishStale)
                assertEquals(evidence.getString("englishBytes"),hash(enFile(id).readBytes()))}
            assertEquals(listOf(id),disk.projects().map{it.id});assertArrayEquals(wav(),disk.audioFile(p).readBytes())
            if(case=="rerun-after") {
                // The real editor's autosave callback must target the committed revision, not
                // the old flat file. A second ordinary rerun must replace an existing selector.
                val manuallyEdited=decoded.toMutableList().apply { this[0]=this[0].copy(text="手動の編集。") }
                InstrumentationRegistry.getInstrumentation().runOnMainSync { vm.updateCues(manuallyEdited) }
                await("manual edit persisted"){disk.loadCues(id)==manuallyEdited}
                assertEquals(decoded,raw(id));assertEquals(english,disk.loadEnglish(id))
                val last=vm.state.value.jobStartedMs
                rerun()
                await("second ordinary rerun replaces the active pair"){val st=vm.state.value
                    st.jobStartedMs>last && !st.running && st.cues==decoded}
                assertEquals(decoded,disk.loadCues(id));assertEquals(decoded,raw(id))
                assertEquals(evidence.getString("englishBytes"),hash(enFile(id).readBytes()))
                Log.i("StudioCommitQA","Editor callback saved into the active revision; a second ordinary rerun replaced it without touching English.")
            }
            Log.i("StudioCommitQA","PASS "+case+": same project and complete tracks after witnessed process death.")
        }
    }
}
