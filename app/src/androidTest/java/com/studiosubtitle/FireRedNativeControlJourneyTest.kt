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

/** Project → Transcribe again → Pipeline controls, with the real 2.36 MB GGUF detector.
 * CI supplies nine seconds of synthetic silence. No recognition, aligner, or model download UI is simulated. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FireRedNativeControlJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val disk get() = StudioStore(app)
    private val qa get() = File(app.cacheDir,"firered-control")
    private fun mark(k:String,c:Int)=File(qa,"$k-$c")
    private fun value(k:String,c:Int)=mark(k,c).takeIf{it.isFile}?.readText()?.trim()?.toIntOrNull()
    private fun release(layer:Int){mark("release",layer).writeText("go")}
    private fun hash(f:File)=MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString(""){"%02x".format(it)}
    private fun waitFor(label:String, test:()->Boolean) {
        val stop=SystemClock.elapsedRealtime()+60_000
        while(!test()) {
            if(SystemClock.elapsedRealtime()>=stop) throw AssertionError("Waiting for $label; job="+vm.state.value.jobControl+
                "; stage="+vm.state.value.stage+"; error="+vm.state.value.error+"; observations="+qa.list().orEmpty().sorted())
            SystemClock.sleep(20)
        }
    }
    private fun held(preset:StudioPreset):Int {
        val installed=preset.required.map { Os.stat(File(disk.models,it.name).path) }
        return File("/proc/self/fd").listFiles().orEmpty().count { file -> runCatching { val fd=Os.stat(file.path)
            installed.any{a->fd.st_dev==a.st_dev && fd.st_ino==a.st_ino} }.getOrDefault(false) }
    }
    private fun tap(label:String)=ui.onNodeWithText(label).performClick()
    private fun rerun(){
        ui.onNodeWithContentDescription("Project tools").performClick()
        tap("Transcribe again");tap("Run again")
    }
    private fun runCase(chronos:Boolean=false, mode:String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("fireDetector")=="trained")
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        val preset=if(chronos) StudioPreset.ChronosAnimeQ5 else StudioPreset.TurboQ8
        assertEquals("https://fixture.invalid/unused-firered-recognizer",preset.model.url)
        assertEquals(2357952L,preset.detector.bytes)
        for((pin,file) in listOf(preset.model to "unused-recognizer",preset.detector to "vad")) {
            val asset=File(qa,file)
            assertEquals(pin.bytes,asset.length());assertEquals(pin.sha,hash(asset));asset.copyTo(File(disk.models,pin.name))
        }
        val wav=File(qa,"quiet.wav"); assertEquals(144000L,StudioMedia.wavSampleCount(wav))
        val project=StudioProject("firered-job",Uri.fromFile(wav).toString(),"Quiet.wav",0,StudioMode.AUDIO,"neutral",1L)
        disk.save(project);wav.copyTo(disk.audioFile(project))
        val ja=listOf(Cue(140,750,"前の編集。","007"))
        val en=StudioEnglishTrack(studioCueFingerprint(ja),"qa",0,listOf(Cue(140,750,"Earlier edit.","007")))
        disk.saveRawJapanese(project.id,listOf(Cue(90,610,"朝です。")));disk.saveCues(project.id,ja,true);disk.saveEnglish(project.id,en)
        fun tracks()=File(app.filesDir,"studio/projects").listFiles().orEmpty()
            .filter{it.name.startsWith(project.id+".") && !it.name.endsWith(".json")}.associate{it.name to hash(it)}
        val before=tracks();val audio=hash(disk.audioFile(project));assertEquals(3,before.size)
        fun cleaned(){
            assertNull(vm.state.value.liveTranscript);assertEquals(0,held(preset))
            assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
            assertEquals(before,tracks());assertEquals(audio,hash(disk.audioFile(project)))
            assertEquals(ja,disk.loadCues(project.id));assertEquals(en,disk.loadEnglish(project.id))
        }
        fun normal(call:Int){
            waitFor("natural detector return and worker terminal"){!vm.state.value.running && value("freed",call)==1}
            assertTrue(vm.state.value.error.orEmpty().startsWith("No Japanese lines were recognized."))
            assertEquals(0,value("status",call));assertEquals(if(chronos)1 else 0,value("mode",call))
            assertEquals(898,value("frames",call));assertEquals(if(chronos)898 else 0,value("n",call))
            assertEquals(if(chronos)1 else 0,value("owns",call))
            val probabilities=mark("probabilities",call);assertEquals(898*4L,probabilities.length())
            // Captured on the unchanged detector in both independent control modes on this API 35 x86_64 fixture.
            assertEquals("The 898 probabilities must stay byte-identical to the pre-fix controls",
                "cb8812ede772fe2ecd8991a11b3287f4bdb8fd2b7802da727452066435d0c094",hash(probabilities))
            Log.i("StudioFireRedQA","Uninterrupted "+preset.name+" call "+call+": 898 trained probabilities SHA256="+hash(probabilities)+
                "; native status 0, returned "+value("n",call)+" values, no speech, input handles closed, tracks preserved.")
            cleaned()
        }
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        app.getSharedPreferences("studio_engine",0).edit().putString("preset",preset.name).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                if(vm.state.value.preset!=preset) ins.runOnMainSync { vm.setPreset(preset) }
                waitFor("verified selected models and project"){vm.state.value.modelsReady && vm.state.value.projects.any{ it.id==project.id }}
                ui.onNodeWithContentDescription("Open latest project").performClick()
                waitFor("saved project is open"){vm.state.value.active?.id==project.id && !vm.state.value.running}
                if(mode=="control"){release(1);release(2);rerun();normal(1);return}
                rerun()
                waitFor("real initial DFSMN and feature/linear stages completed"){value("initial",1)==1}
                assertEquals(if(chronos)1 else 0,value("mode",1));assertTrue(vm.state.value.stage.contains("FireRedVAD"))
                assertTrue(held(preset)>=2);assertNull(value("status",1));assertNull(value("residual",1))
                tap("Pipeline");ui.onNodeWithText("STUDIO SUBTITLE / SETTINGS").assertIsDisplayed()
                var point=1
                if(mode=="stop") {
                    tap("Stop");ui.onNodeWithText("Stopping…").assertIsDisplayed()
                    assertTrue(vm.state.value.running);assertNull(value("freed",1))
                    release(1)
                } else {
                    tap("Pause");ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    assertEquals(StudioJobControl.PAUSING,vm.state.value.jobControl)
                    release(1)
                    waitFor("detector parked, or first residual was incorrectly computed"){
                        vm.state.value.jobControl==StudioJobControl.PAUSED || value("residual",1)!=null || value("status",1)!=null}
                    assertEquals("Pause crossed another real trained detector block",StudioJobControl.PAUSED,vm.state.value.jobControl)
                    ui.onNodeWithText("Paused").assertIsDisplayed();assertNull(value("residual",1));assertNull(value("freed",1))
                    if(mode=="resumeStop"){
                        assertTrue(ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                        waitFor("launcher"){ins.uiAutomation.rootInActiveWindow?.packageName?.toString()?.let { it!=app.packageName }==true}
                        SystemClock.sleep(250)
                        val wall=SystemClock.elapsedRealtime();val start=android.os.Process.getElapsedCpuTime()
                        SystemClock.sleep(2000)
                        val spent=android.os.Process.getElapsedCpuTime()-start;val duration=SystemClock.elapsedRealtime()-wall
                        assertTrue("Acknowledged pause kept CPU busy: $spent/$duration",spent*2<duration)
                        Log.i("StudioFireRedQA","Paused process CPU $spent ms / wall $duration ms; native call not returned.")
                        app.startActivity(requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        waitFor("project foreground"){ins.uiAutomation.rootInActiveWindow?.packageName?.toString()==app.packageName}
                        ui.onNodeWithText("Paused").assertIsDisplayed();assertNull(value("residual",1))
                        tap("Resume");waitFor("resumed detector completed a real residual block"){value("residual",1)==2}
                        point=2
                        tap("Stop");ui.onNodeWithText("Stopping…").assertIsDisplayed()
                        release(2)
                    } else tap("Stop")
                }
                waitFor("native status or evidence real workload continued after UI Stop"){
                    value("status",1)!=null || (point==1 && value("residual",1)!=null) || value("frames",1)!=null}
                if(point==1) assertNull("Stop crossed another trained DFSMN block",value("residual",1))
                assertNull("Stop let detector reach final probability output",value("frames",1))
                waitFor("native abort and teardown"){value("status",1)!=null && value("freed",1)==1 && !vm.state.value.running}
                assertEquals("Detector must return its interrupted status, not success/no speech",1,value("status",1))
                assertEquals(0,value("n",1));assertEquals(0,value("owns",1));assertEquals(StudioJobControl.UNAVAILABLE,vm.state.value.jobControl)
                assertNull(vm.state.value.error);assertTrue(vm.state.value.info.orEmpty().contains("cancelled",true));cleaned()
                Log.i("StudioFireRedQA","$mode "+preset.name+" stopped after layer witness $point, actual native status 1, no output, freed, verified descriptors and scratch released, previous audio/raw/edits/English exact.")
                if(mode=="stop" || mode=="resumeStop"){
                    tap("Studio");rerun();normal(2)
                }
            } finally {
                if(vm.state.value.running) ins.runOnMainSync { vm.cancel() }
                release(1);release(2)
            }
        }
    }
    @Test fun originalSegmentsControl()=runCase(mode="control")
    @Test fun originalProbabilitiesControl()=runCase(true,"control")
    @Test fun stopOrdinaryDetectorAndReuse()=runCase(mode="stop")
    @Test fun pauseResumeChronosThenStopAndReuse()=runCase(true,"resumeStop")
    @Test fun stopChronosWhileAlreadyPaused()=runCase(true,"pausedStop")
}
