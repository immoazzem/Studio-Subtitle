package com.studiosubtitle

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
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** No mock model, recognizer, subtitle, golden text, or supplied activity result. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class TrainedTinyFilesTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val app get()=ins.targetContext.applicationContext as StudioApplication
    private val vm get()=app.studio
    private fun waitFor(label:String,ms:Long=25_000,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+ms
        var last=0L
        while(!condition()) {
            val s=vm.state.value; val now=SystemClock.elapsedRealtime()
            if (now-last>15_000L) {
                Log.i("TrainedTinyQA","Waiting "+label+" running="+s.running+" phase="+s.stage+" error="+s.error);last=now
            }
            if(now>=end) throw AssertionError("Timed out: "+label+", stage="+s.stage+", error="+s.error)
            SystemClock.sleep(70)
        }
    }
    private fun digest(f:File):String {
        val d=MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s->val buf=ByteArray(65536);while(true){val n=s.read(buf);if(n<0)break;d.update(buf,0,n)} }
        return d.digest().joinToString(""){"%02x".format(it)}
    }
    @Test fun ordinarySavedAudioUsesRealWeightsAndPublishesBothFiles() {
        assertEquals(35,Build.VERSION.SDK_INT);assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        assertEquals(2,Runtime.getRuntime().availableProcessors())
        val tiny=StudioPreset.QaTrainedTiny
        val disk=StudioStore(app);val inputs=File(app.filesDir,"trained-tiny")
        assertEquals(setOf("ggml-tiny.bin"),tiny.recipe.modelFiles)
        assertFalse(StudioPreset.entries.filter { it!=tiny }.any { tiny.model.name in it.recipe.modelFiles })
        assertEquals(77691713L,tiny.model.bytes)
        assertTrue(disk.projects().isEmpty())
        for(m in listOf(tiny.model,StudioModels.vad)) {
            val f=File(inputs,m.name)
            assertEquals(m.bytes,f.length()); assertEquals(m.sha,digest(f))
            assertFalse(File(disk.models,m.name).exists());f.copyTo(File(disk.models,m.name))
        }
        val wav=File(inputs,"neutral.wav");assertEquals(144000L,StudioMedia.wavSampleCount(wav))
        val uri=Uri.fromFile(wav)
        val p=StudioProject("trained-tiny-files",uri.toString(),"Fleurs Tiny.wav",0,StudioMode.AUDIO,disk.fingerprint(uri),1)
        disk.save(p);wav.copyTo(disk.audioFile(p))
        assertTrue(disk.loadCues(p.id).isEmpty());assertNull(disk.rawJapaneseSrt(p.id));assertNull(disk.loadEnglish(p.id))
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                ui.onNodeWithText("Pipeline").performClick()
                ui.onNodeWithText("Trained multilingual Tiny for this disposable QA run only.").performScrollTo().performClick()
                waitFor("unique Tiny row selected"){vm.state.value.preset==tiny && vm.state.value.modelsReady}
                ui.onNodeWithText("Done").performClick()
                ui.onNodeWithContentDescription("Open latest project").performClick()
                waitFor("project"){vm.state.value.active?.id==p.id && !vm.state.value.running}
                assertNull(vm.state.value.secondPreset);assertEquals(NativeSensitivity.Balanced,vm.state.value.sensitivity)
                val prior=vm.state.value.jobStartedMs;val start=SystemClock.elapsedRealtime()
                ui.onNodeWithText("Transcribe saved audio").assertIsEnabled().performScrollTo().performClick()
                waitFor("fresh ordinary worker accepted",15_000){vm.state.value.jobStartedMs>prior}
                waitFor("trained decode and saved media result",480_000){!vm.state.value.running}
                val s=vm.state.value;assertNull(s.error,s.error)
                for(prefix in listOf("Detecting speech","Loading Whisper Tiny (QA only)","Transcribing Japanese speech","Saving subtitles"))
                    assertTrue("Missing phase "+prefix+"; trace="+s.jobTrace,s.jobTrace.any { it.label.startsWith(prefix) })
                assertTrue(s.hasRawJapanese && s.savedCues)
                val rows=disk.loadCues(p.id);val raw=requireNotNull(disk.rawJapaneseSrt(p.id)).readBytes()
                val displayed=Subtitle.projectSrt(rows).toByteArray(Charsets.UTF_8)
                val rawRows=StudioSrtImport.parseProject(raw)
                assertTrue(rows.isNotEmpty() && rawRows.isNotEmpty())
                for(c in rows+rawRows) assertTrue("Cue outside nine-second source",c.text.isNotBlank() && c.startMs>=0 && c.startMs<c.endMs && c.endMs<=9000)
                assertEquals(rows,s.cues);assertNull(disk.loadEnglish(p.id));assertNull(s.fidelityTinyQa)
                val ms=SystemClock.elapsedRealtime()-start
                Log.i("TrainedTinyQA","REAL DECODE: "+ms+" wall ms; raw="+rawRows.size+" editable="+rows.size+" heap-limit="+Runtime.getRuntime().maxMemory())
                val files=StudioRealFilesQa(ins)
                ui.onNode(hasText("Export") and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab)).performClick()
                fun save(label:String,name:String,info:String,b:ByteArray):Uri {
                    val action=hasText(label) and hasClickAction()
                    return files.readback(label,name,b,StudioSrtImport.parseProject(b),tap={
                        ui.onNode(action).performScrollTo()
                        waitFor("enabled "+label) { ui.onAllNodes(action and isEnabled()).fetchSemanticsNodes().size==1 }
                        ui.onNode(action).assertIsDisplayed().performTouchInput { click(center) }
                    },awaitAppWrite={
                        waitFor("provider "+label){!vm.state.value.running && (vm.state.value.info==info || vm.state.value.error!=null)}
                        assertNull(vm.state.value.error,vm.state.value.error);assertEquals(info,vm.state.value.info)
                    })
                }
                val editDoc=save("Save file","Fleurs Tiny.ja.srt","SRT exported.",displayed)
                val rawDoc=save("Save Raw Japanese SRT","Fleurs Tiny.raw.ja.srt","Raw Japanese SRT saved.",raw)
                assertNotEquals(editDoc,rawDoc);assertArrayEquals(raw,files.read(rawDoc));assertArrayEquals(displayed,files.read(editDoc))
                assertEquals(rows,StudioStore(app).loadCues(p.id));assertNull(disk.loadEnglish(p.id))
                Log.i("TrainedTinyQA","FILES COMPLETE: two distinct provider documents re-read; independent oracle runs outside Android.")
            } finally { if(vm.state.value.running) ins.runOnMainSync { vm.cancel() } }
        }
    }
}
