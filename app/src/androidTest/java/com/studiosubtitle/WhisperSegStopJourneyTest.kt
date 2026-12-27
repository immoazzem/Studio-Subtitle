package com.studiosubtitle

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

/** Real CPU OrtSession.run through the ordinary Chronos project worker. The staged graph is
 * a bounded synthetic workload, not evidence about a trained model or transcription quality. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class WhisperSegStopJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val disk get() = StudioStore(app)
    private val qa get() = File(app.cacheDir, "whisperseg-stop-qa")
    private fun witness(name:String) = File(qa,name).takeIf { it.isFile }?.readText()
    private fun hash(f:File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    private fun waitFor(label:String, ms:Long=40_000, test:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+ms
        while(!test()) {
            if(SystemClock.elapsedRealtime()>=end) throw AssertionError("Waiting for "+label+
                "; state="+vm.state.value.jobControl+"; stage="+vm.state.value.stage+"; error="+vm.state.value.error+
                "; exit1="+witness("exit-1")+"; exit2="+witness("exit-2"))
            SystemClock.sleep(20)
        }
    }
    private fun tap(label:String) = ui.onNodeWithText(label).performClick()
    private fun rerun() {
        ui.onNodeWithContentDescription("Project tools").performClick()
        tap("Transcribe again"); tap("Run again")
    }
    private fun activeNativeRun(n:Int):Boolean {
        val tid=witness("entered-"+n)?.toLongOrNull() ?: return false
        if(witness("exit-"+n)!=null) return false
        return Thread.getAllStackTraces().any { (thread, trace) ->
            thread.id==tid && trace.any { it.className=="ai.onnxruntime.OrtSession" && it.methodName=="run" && it.isNativeMethod }
        }
    }
    private fun holdCount():Int {
        val ids=StudioPreset.ChronosAnimeWhisperSeg.required.map { Os.stat(File(disk.models,it.name).path) }
        return File("/proc/self/fd").listFiles().orEmpty().count { f -> runCatching {
            val s=Os.stat(f.path); ids.any { it.st_dev==s.st_dev && it.st_ino==s.st_ino }
        }.getOrDefault(false) }
    }
    private fun saved(id:String) = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter { it.name.startsWith(id+".") && !it.name.endsWith(".json") }.associate { it.name to hash(it) }

    private fun scenario(pendingPause:Boolean) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ortStopFixture")=="bounded-loop")
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        val preset=StudioPreset.ChronosAnimeWhisperSeg
        assertEquals("https://fixture.invalid/bounded-detector",preset.detector.url)
        assertEquals("https://fixture.invalid/unused-generator",preset.model.url)
        for((pin,name) in listOf(preset.detector to "detector.onnx",preset.model to "unused-generator")) {
            val src=File(qa,name); assertEquals(pin.bytes,src.length()); assertEquals(pin.sha,hash(src))
            src.copyTo(File(disk.models,pin.name))
        }
        val src=File(qa,"silence.wav")
        assertEquals(16000L,StudioMedia.wavSampleCount(src))
        val p=StudioProject("ort-stop",Uri.fromFile(src).toString(),"Detector control.wav",0,StudioMode.AUDIO,"ort-silence",1L)
        disk.save(p);src.copyTo(disk.audioFile(p))
        val ja=listOf(Cue(140,750,"前の編集。","007"))
        val en=StudioEnglishTrack(studioCueFingerprint(ja),"qa",0,listOf(Cue(140,750,"Earlier edit.","007")))
        disk.saveRawJapanese(p.id,listOf(Cue(90,610,"朝です。")));disk.saveCues(p.id,ja,true);disk.saveEnglish(p.id,en)
        val old=saved(p.id);assertEquals(3,old.size)
        val wav=hash(disk.audioFile(p))
        fun verifyCleanup() {
            assertNull(vm.state.value.liveTranscript)
            assertEquals(0,holdCount());assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
            assertEquals(wav,hash(disk.audioFile(p)));assertEquals(old,saved(p.id))
            assertEquals(ja,disk.loadCues(p.id));assertEquals(en,disk.loadEnglish(p.id))
        }
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        app.getSharedPreferences("studio_engine",0).edit().putString("preset",preset.name).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                // Apply the same persisted preselection even if the application initialized before launch.
                if(vm.state.value.preset!=preset) ins.runOnMainSync { vm.setPreset(preset) }
                waitFor("normal project readiness"){vm.state.value.modelsReady && vm.state.value.projects.any{it.id==p.id}}
                ui.onNodeWithContentDescription("Open latest project").performClick()
                waitFor("opened project"){vm.state.value.active?.id==p.id && !vm.state.value.running}
                rerun();tap("Pipeline")
                waitFor("selected worker executing the JNI OrtSession.run"){activeNativeRun(1)}
                assertTrue(vm.state.value.stage.contains("WhisperSeg"));assertTrue(holdCount()>=2)
                if(pendingPause) {
                    tap("Pause")
                    ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    assertEquals(StudioJobControl.PAUSING,vm.state.value.jobControl)
                    assertTrue("No false Paused acknowledgment while ONNX computes",activeNativeRun(1))
                }
                val start=SystemClock.elapsedRealtime()
                tap("Stop")
                // Old code still classifies the eventual final checkpoint as cancellation, so
                // terminal UI text alone is a false positive. Check what ORT itself returned.
                waitFor("real native result",180_000){witness("exit-1")!=null}
                val elapsed=SystemClock.elapsedRealtime()-start
                val exit=requireNotNull(witness("exit-1"))
                Log.i("StudioOrtStopQA","User Stop, pendingPause="+pendingPause+", actual native result="+exit+", return observed after "+elapsed+" ms")
                assertTrue("Active ORT finished instead of terminating after UI Stop: "+exit,
                    exit.startsWith("ORT:") && exit.contains("terminat",ignoreCase=true))
                waitFor("worker classified cancellation and released models"){!vm.state.value.running}
                assertTrue(vm.state.value.info.orEmpty().contains("cancelled",true));assertNull(vm.state.value.error)
                verifyCleanup()
                if(!pendingPause) {
                    tap("Studio");rerun();tap("Pipeline")
                    waitFor("second run inside JNI"){activeNativeRun(2)}
                    tap("Pause");ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    assertEquals(StudioJobControl.PAUSING,vm.state.value.jobControl);assertTrue(activeNativeRun(2))
                    waitFor("naturally completed native graph and paused checkpoint",180_000){
                        vm.state.value.jobControl==StudioJobControl.PAUSED && witness("exit-2")=="RETURNED"
                    }
                    ui.onNodeWithText("Paused").assertIsDisplayed()
                    assertTrue(vm.state.value.running);assertTrue(holdCount()>=2);assertNull(witness("entered-3"))
                    tap("Resume");waitFor("resumed without re-running ONNX"){!vm.state.value.running}
                    assertTrue(vm.state.value.error.orEmpty().startsWith("No Japanese lines were recognized."))
                    verifyCleanup();assertNull(witness("entered-3"))
                    Log.i("StudioOrtStopQA","Fresh graph returned normally; Pause stayed pending until graph exit; Resume produced no-speech with no extra graph; all tracks and WAV unchanged; model handles released.")
                }
            } finally {
                if(vm.state.value.running) ins.runOnMainSync { vm.cancel() }
            }
        }
    }
    @Test fun stopDuringDetectorThenPauseResumeFreshRun() = scenario(false)
    @Test fun stopWhileDetectorPauseIsPending() = scenario(true)
}
