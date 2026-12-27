package com.studiosubtitle

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real FireRed and CrispASR Whisper CPU graphs with the upstream tensor-free testing file.
 * Only the speech pin and passive native witnesses/rendezvous differ from the ordinary worker. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NativeWhisperStopJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val disk get() = StudioStore(app)
    private val qa get() = File(app.cacheDir,"native-stop-qa")
    private fun marker(name:String) = File(qa,name)
    private fun release(i:Int) { marker("release"+i+"-1").writeText("go") }
    private fun value(name:String) = if(marker(name).isFile) marker(name).readText().trim().toIntOrNull() else null
    private fun hash(b:ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun await(label:String, ms:Long=30_000, pred:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+ms
        while(!pred()) {
            if(SystemClock.elapsedRealtime()>=end) throw AssertionError("Waiting for "+label+"; state="+vm.state.value.jobControl+
                " stage="+vm.state.value.stage+" error="+vm.state.value.error+" probe="+qa.list().orEmpty().sorted().joinToString())
            SystemClock.sleep(25)
        }
    }
    private fun tap(s:String) = ui.onNodeWithText(s).performClick()
    private fun saved(id:String) = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter{it.name.startsWith(id+".") && !it.name.endsWith(".json")}.associate{it.name to hash(it.readBytes())}
    private fun held():Int {
        val inodes=listOf(StudioModels.speech,StudioModels.vad).map{Os.stat(File(disk.models,it.name).path)}
        return File("/proc/self/fd").listFiles().orEmpty().count { f -> runCatching{ val s=Os.stat(f.path)
            inodes.any{it.st_dev==s.st_dev && it.st_ino==s.st_ino} }.getOrDefault(false) }
    }
    private fun rerun() {
        ui.onNodeWithContentDescription("Project tools").performClick()
        tap("Transcribe again"); tap("Run again")
    }
    private fun scenario(pauseFirst:Boolean, stopWhilePaused:Boolean=false) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("nativeStopFixture")=="tensor-free")
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        assertEquals("https://fixture.invalid/empty-whisper",StudioModels.speech.url)
        val source=marker("speech.wav"); assertEquals(144000L,StudioMedia.wavSampleCount(source))
        for((p,src) in listOf(StudioModels.speech to marker("dummy-weights-free"),StudioModels.vad to marker("vad"))) {
            assertEquals(p.bytes,src.length()); assertEquals(p.sha,hash(src.readBytes()))
            src.copyTo(File(disk.models,p.name))
        }
        val project=StudioProject("cpu-stop",Uri.fromFile(source).toString(),"Morning.wav",0,StudioMode.AUDIO,"neutral",1L)
        disk.save(project); source.copyTo(disk.audioFile(project))
        val ja=listOf(Cue(140,750,"前の編集。","007"))
        val en=StudioEnglishTrack(studioCueFingerprint(ja),"qa",0,listOf(Cue(140,750,"Earlier edit.","007")))
        disk.saveRawJapanese(project.id,listOf(Cue(90,610,"朝です。")));disk.saveCues(project.id,ja,true);disk.saveEnglish(project.id,en)
        val previous=saved(project.id);assertEquals(3,previous.size)
        val wav=hash(disk.audioFile(project).readBytes())
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                await("installed files and project"){vm.state.value.modelsReady && vm.state.value.projects.any{it.id==project.id}}
                ui.onNodeWithContentDescription("Open latest project").performClick()
                await("ordinary project screen"){vm.state.value.active?.id==project.id && !vm.state.value.running}
                rerun()
                await("real Whisper CPU node after FireRed, not model load",60_000){value("node1-1")==1}
                val workers=requireNotNull(value("workers1-1"));assertTrue("Real graph must have at least two active CPU workers",workers>=2)
                assertTrue(vm.state.value.stage.contains("Chunk")); assertTrue(held()>=2)
                tap("Pipeline"); ui.onNodeWithText("STUDIO SUBTITLE / SETTINGS").assertIsDisplayed()
                if(pauseFirst) {
                    tap("Pause"); await("pending pause"){vm.state.value.jobControl==StudioJobControl.PAUSING}
                    ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    // The control polls JNI no more than once per 80 ms. This rendezvous spans one poll interval.
                    SystemClock.sleep(120);release(1)
                    await("first CPU-node poll or positive witness that compute continued"){
                        vm.state.value.jobControl==StudioJobControl.PAUSED || value("node2-1")!=null || value("result-1")!=null}
                    assertEquals("Pause passed another real CPU node instead of parking in the active Whisper graph",
                        StudioJobControl.PAUSED,vm.state.value.jobControl)
                    ui.onNodeWithText("Paused").assertIsDisplayed(); assertNull(value("node2-1")); assertNull(value("result-1"))
                    assertTrue(ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                    await("launcher foreground"){ins.uiAutomation.rootInActiveWindow?.packageName?.toString()?.let{it!=app.packageName}==true}
                    SystemClock.sleep(250) // Exclude launcher-transition work from the pause sample.
                    val t=SystemClock.elapsedRealtime();val cpu=android.os.Process.getElapsedCpuTime()
                    SystemClock.sleep(2200)
                    val wall=SystemClock.elapsedRealtime()-t;val spent=android.os.Process.getElapsedCpuTime()-cpu
                    Log.i("StudioCpuStopQA","Paused "+workers+"-worker graph in background: process CPU "+spent+" ms / wall "+wall+" ms")
                    assertTrue("An acknowledged Pause must not keep even half a CPU core spinning: "+spent+" CPU ms / "+wall+" wall ms",spent*2<wall)
                    app.startActivity(requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    await("activity returned"){ins.uiAutomation.rootInActiveWindow?.packageName?.toString()==app.packageName}
                    ui.onNodeWithText("Paused").assertIsDisplayed(); assertNull(value("node2-1")); assertTrue(held()>=2)
                    if(!stopWhilePaused) {
                        tap("Resume");await("resumed real CPU reached a second computed node"){value("node2-1")==2}
                    }
                } else release(2)
                val stopNode=if(pauseFirst && !stopWhilePaused)2 else 1
                var go=SystemClock.elapsedRealtime()
                tap("Stop")
                if(!stopWhilePaused) {
                    await("pending stop before CPU may return"){vm.state.value.jobControl==StudioJobControl.STOPPING}
                    ui.onNodeWithText("Stopping…").assertIsDisplayed();ui.onNodeWithText("Stop").assertIsNotEnabled()
                    assertTrue(vm.state.value.running);assertNull(value("closed-1"))
                    SystemClock.sleep(120);go=SystemClock.elapsedRealtime();release(stopNode)
                }
                await("native abort or evidence it carried on after Stop",12_000){
                    value("aborted-1")!=null || (!pauseFirst && value("node2-1")!=null) || value("result-1")!=null }
                assertEquals("ggml carried on after UI Stop without recording GGML_STATUS_ABORTED at the held CPU node",
                    stopNode,value("aborted-1"))
                await("actual native result, session close and worker cleanup"){value("closed-1")!=null && !vm.state.value.running}
                assertTrue("Whisper must return an interrupted result",requireNotNull(value("result-1"))!=0)
                assertEquals(value("aborted-1"),value("closed-1"))
                assertEquals(1,value("bound-from-clear-1"));assertEquals(1,value("cleared-1"))
                val elapsed=SystemClock.elapsedRealtime()-go
                assertNull(vm.state.value.error);assertTrue(vm.state.value.info.orEmpty().contains("cancelled",true))
                assertNull(vm.state.value.liveTranscript);assertEquals(0,held())
                assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
                assertEquals(previous,saved(project.id));assertEquals(wav,hash(disk.audioFile(project).readBytes()))
                assertEquals(ja,disk.loadCues(project.id));assertEquals(en,disk.loadEnglish(project.id))
                Log.i("StudioCpuStopQA","Actual ggml abort after node "+value("aborted-1")+", Whisper returned "+value("result-1")+
                    ", close returned, both model descriptors released, saved audio/raw/edited/English unchanged; "+elapsed+" ms after Stop/unblocking; pauseFirst="+pauseFirst+" stopWhilePaused="+stopWhilePaused)
                if(!pauseFirst){
                    tap("Studio")
                    rerun()
                    // One session decodes every speech group, and closes after its *last* call.
                    fun closes() = qa.list().orEmpty().mapNotNull {
                        if(it.startsWith("closed-")) it.removePrefix("closed-").toIntOrNull() else null
                    }.sorted()
                    await("second session close and terminal no-lines result",120_000) {
                        !vm.state.value.running && closes().any { it > 1 } && vm.state.value.error != null
                    }
                    val closed=closes();assertEquals(2,closed.size);assertEquals(1,closed.first())
                    val last=closed.last();assertTrue("The control must reuse a single session for multiple groups",last>=3)
                    for(call in 2..last) {
                        assertEquals("Uninterrupted Whisper status, group "+call,0,value("result-"+call))
                        assertNull(value("aborted-"+call));assertTrue(requireNotNull(value("nodes-"+call))>2)
                        assertEquals("No stale callback or data before binding",1,value("bound-from-clear-"+call))
                        assertEquals("Backend callback and data cleared after return",1,value("cleared-"+call))
                    }
                    assertTrue(vm.state.value.error.orEmpty().startsWith("No Japanese lines were recognized."))
                    assertEquals(previous,saved(project.id));assertEquals(wav,hash(disk.audioFile(project).readBytes()))
                    assertEquals(0,held());assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
                    Log.i("StudioCpuStopQA","Fresh session completed "+(last-1)+" speech groups (nodes "+
                        (2..last).map{value("nodes-"+it)}+"), every Whisper status 0 with cleared callback/data; saved tracks unchanged. No recognition claim.")
                }
            } finally {
                if(vm.state.value.running) ins.runOnMainSync { vm.cancel() }
                release(1);release(2)
            }
        }
    }
    @Test fun stopInsideCpuNodeThenReuseWorker() = scenario(false)
    @Test fun pauseHomeResumeThenStopInsideCpuNode() = scenario(true)
    @Test fun stopWhileCpuIsPausedWithoutResume() = scenario(true,true)
}
