package com.studiosubtitle

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.system.Os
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
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Normal saved-project Translate path; the only substituted catalog data is the neutral GGUF pin.
 * Native witnesses observe completed tensors/CPU decode calls, never implement cancellation. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class HyMtLoadControlJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val store get() = StudioStore(app)
    private val qa get() = File(app.cacheDir, "hymt-load-control")
    private fun marker(key: String, attempt: Int = 1) = File(qa, "$key-$attempt")
    private fun value(key: String, attempt: Int = 1) =
        marker(key,attempt).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull()
    private fun arm(key: String) = marker("arm-$key").writeText("requested")
    private fun release(key: String) = marker("release-$key").writeText("continue")
    private fun tap(label: String) = ui.onNodeWithText(label).assertIsEnabled().performClick()
    private fun waitFor(label: String, predicate: () -> Boolean) {
        val stop = SystemClock.elapsedRealtime()+50_000
        while (!predicate()) {
            if (SystemClock.elapsedRealtime() >= stop) throw AssertionError(
                "Waiting for $label; phase="+vm.state.value.jobControl+"; info="+vm.state.value.info+
                    "; error="+vm.state.value.error+"; observations="+qa.list().orEmpty().sorted())
            SystemClock.sleep(20)
        }
    }
    private fun hash(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    private fun held(file: File): Int {
        val target = Os.stat(file.path)
        return File("/proc/self/fd").listFiles().orEmpty().count { entry ->
            runCatching { val found = Os.stat(entry.path); found.st_ino==target.st_ino && found.st_dev==target.st_dev }.getOrDefault(false)
        }
    }
    private fun runCase(mode: String) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("hyMtLoad") == "generated")
        assertEquals("x86_64", Build.SUPPORTED_ABIS.first())
        val pin = StudioTranslationModel.file
        assertEquals("https://fixture.invalid/neutral-hunyuan.gguf",pin.url)
        val fixture = File(qa,"fixture.gguf")
        assertTrue(fixture.length() in 16_384L..524_288L); assertEquals(pin.bytes,fixture.length()); assertEquals(pin.sha,hash(fixture))
        val installed = fixture.copyTo(File(store.models,pin.name))
        val raw = "0009\r\n00:00:02,501 --> 00:00:04,007\r\n朝です。\r\n\r\n007\r\n00:00:01,027 --> 00:00:03,113\r\nPlatform 4\r\n".toByteArray()
        val original = StudioSrtImport.parseProject(raw)
        val edited = original.mapIndexed { i,c -> if (i==0) c.copy(text="駅です。") else c }
        val p = StudioProject("native-hymt-load", "", "Neutral.srt", -1, StudioMode.SUBTITLE_ONLY, "qa-neutral", 1L)
        store.storeSubtitleImport(p,original,raw); store.saveCues(p.id,edited,true)
        val old = StudioEnglishTrack(studioCueFingerprint(original),"previous result",0,
            original.mapIndexed { i,c -> if(i==0)c.copy(text="Earlier subtitle.") else c })
        store.saveEnglish(p.id,old)
        fun files() = File(app.filesDir,"studio/projects").listFiles().orEmpty().filter {
            it.name.startsWith(p.id+".") && !it.name.endsWith(".json")
        }.associate { it.name to hash(it) }
        val before = files(); assertEquals(3,before.size)
        fun sources() {
            assertArrayEquals(raw,requireNotNull(store.rawJapaneseSrt(p.id)).readBytes())
            assertEquals(edited,store.loadCues(p.id))
            assertFalse(store.audioFile(p).exists()); assertEquals(pin.sha,hash(installed))
        }
        fun success(n: Int) {
            waitFor("completed neutral inference and closed native session") { !vm.state.value.running && value("closed",n)==1L }
            assertNull(vm.state.value.error,vm.state.value.error)
            assertEquals(1L,value("loader-return",n)); assertEquals(1L,value("context",n))
            assertEquals(1L,value("generated",n))
            assertTrue((value("tensor3",n)?:0)>(value("tensor2",n)?:0))
            val actual = requireNotNull(store.loadEnglish(p.id))
            assertEquals(edited.mapIndexed { i,c -> if(i==0)c.copy(text="A") else c }, actual.cues)
            assertTrue(actual.matches(edited)); assertEquals(pin.name,actual.model)
            assertFalse(vm.state.value.englishStale); assertEquals(0,held(installed)); sources()
            Log.i("StudioHyLoadQA","PASS attempt $n: actual neutral Hunyuan CPU prompt="+value("prompt",n)+
                " tokens; sampled A then EOS; untouched passthrough, IDs, exact times and edited/raw Japanese; model descriptors closed.")
        }
        fun start(n: Int) {
            File(qa,"attempt").writeText(n.toString())
            ui.onNodeWithText("Update English").assertIsEnabled().performScrollTo().performClick()
        }
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("saved project on Home") { vm.state.value.projects.any { it.id==p.id } && !vm.state.value.running }
            ui.onNodeWithContentDescription("Open latest project").assertIsEnabled().performClick()
            waitFor("saved Japanese and stale previous English open") { vm.state.value.active?.id==p.id && !vm.state.value.running }
            assertTrue(vm.state.value.englishStale); assertEquals(old,vm.state.value.englishTrack)
            try {
                if(mode=="control") { start(1); success(1); return }
                val duringDecode = mode=="decode"
                val first = if(duringDecode) "prompt" else "tensor1"
                val next = if(duringDecode) "generated" else "tensor2"
                arm(first)
                if(mode=="resume" || duringDecode) arm(next)
                start(1)
                waitFor("actual first work boundary $first") { value(first)!=null || !vm.state.value.running }
                assertTrue("no genuine $first: "+vm.state.value.error, (value(first)?:0)>0)
                assertTrue("Verified model must remain held inside JNI", held(installed)>=2)
                assertNull(value(next))
                if(duringDecode) assertEquals(1L,value("context")) else assertNull(value("loader-return"))
                if(mode=="stop") {
                    tap("Stop"); ui.onNodeWithText("Stopping…").assertIsDisplayed()
                    release(first)
                } else {
                    tap("Pause"); ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    assertEquals(StudioJobControl.PAUSING,vm.state.value.jobControl)
                    release(first)
                    waitFor("acknowledged pause or evidence another step ran") {
                        vm.state.value.jobControl==StudioJobControl.PAUSED || value(next)!=null || !vm.state.value.running
                    }
                    assertEquals("Pause crossed another native $next boundary without waiting",
                        StudioJobControl.PAUSED,vm.state.value.jobControl)
                    ui.onNodeWithText("Paused").assertIsDisplayed(); assertNull(value(next)); assertNull(value("closed"))
                    if(mode=="resume") {
                        assertTrue(ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                        waitFor("launcher active") { ins.uiAutomation.rootInActiveWindow?.packageName?.toString()?.let { it!=app.packageName }==true }
                        SystemClock.sleep(250)
                        val wall=SystemClock.elapsedRealtime(); val cpu=android.os.Process.getElapsedCpuTime()
                        SystemClock.sleep(2000)
                        val elapsed=SystemClock.elapsedRealtime()-wall; val spent=android.os.Process.getElapsedCpuTime()-cpu
                        assertTrue("Paused process CPU $spent ms / $elapsed ms",spent*2<elapsed)
                        assertNull(value(next)); assertNull(value("loader-return"))
                        val intent=requireNotNull(app.packageManager.getLaunchIntentForPackage(app.packageName))
                        app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        waitFor("app foreground") { ins.uiAutomation.rootInActiveWindow?.packageName?.toString()==app.packageName }
                        ui.onNodeWithText("Paused").assertIsDisplayed(); tap("Resume")
                        waitFor("resumed same model file") { value(next)!=null }
                        assertTrue(requireNotNull(value(next))>requireNotNull(value(first))); assertNull(value("loader-return"))
                        release(next); success(1)
                        Log.i("StudioHyLoadQA","PASS loader resumed in place after " + value(first) + " tensor bytes; advanced to " + value(next) +
                            " bytes; acknowledged background CPU $spent ms / wall $elapsed ms; same attempt decoded normally.")
                        return
                    }
                    if(duringDecode) {
                        tap("Resume"); waitFor("first sampled A decoded") { value("generated")==1L }
                        tap("Stop"); ui.onNodeWithText("Stopping…").assertIsDisplayed(); release("generated")
                    } else tap("Stop")
                }
                waitFor("closed native resources or next tensor incorrectly loaded") {
                    value("closed")!=null || (!duringDecode && value("tensor2")!=null)
                }
                if(!duringDecode) {
                    assertNull("Stop loaded another real tensor after the request",value("tensor2"))
                }
                waitFor("terminal cancellation") { !vm.state.value.running && value("closed")==1L }
                assertNull(vm.state.value.error,vm.state.value.error)
                assertTrue(vm.state.value.info,vm.state.value.info.orEmpty().contains("cancelled",true))
                assertEquals(StudioJobControl.UNAVAILABLE,vm.state.value.jobControl)
                if(!duringDecode) {
                    assertEquals("llama_model_load_from_file_ptr must return null on cancellation",0L,value("loader-return"))
                    assertNull("No llama context can be created after interrupted model loading",value("context"))
                    assertNull(value("prompt")); assertNull(value("generated"))
                }
                assertEquals(before,files()); sources(); assertEquals(old,store.loadEnglish(p.id)); assertTrue(vm.state.value.englishStale)
                assertEquals(StudioInstalledTranslation.State.VERIFIED,StudioInstalledTranslation.state(installed)); assertEquals(0,held(installed))
                Log.i("StudioHyLoadQA","PASS $mode; first=$first value="+value(first)+"; native loader-return="+value("loader-return")+
                    "; context="+value("context")+"; prior three subtitle files byte-identical, verified descriptor(s) closed, no model damage or partial English.")
                if(mode=="provider") {
                    // Same Activity, project, model, and data directory for all four OS results.
                    // Capture the old English before retry; read it AGAIN after publishing the new track.
                    val picker=StudioRealFilesQa(ins)
                    ui.onNode(hasText("Export") and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab))
                        .assertIsEnabled().performClick()
                    fun expected(first: String) = ("0009\n00:00:02,501 --> 00:00:04,007\n"+first+
                        "\n\n007\n00:00:01,027 --> 00:00:03,113\nPlatform 4\n").toByteArray()
                    fun save(label:String, suffix:String, done:String, bytes:ByteArray, rows:List<Cue>) =
                        picker.readback(label,"Neutral"+suffix,bytes,rows,tap={
                            ui.onNode(hasText(label) and hasClickAction()).performScrollTo().assertIsDisplayed()
                                .assertIsEnabled().performTouchInput { click(center) }
                        },awaitAppWrite={
                            waitFor("provider return for "+label) { !vm.state.value.running &&
                                (vm.state.value.info==done || vm.state.value.error!=null) }
                            assertNull(vm.state.value.error,vm.state.value.error)
                            assertEquals(done,vm.state.value.info);assertEquals(p.id,vm.state.value.active?.id)
                        })
                    val previous=expected("Earlier subtitle.");val japanese=expected("駅です。");val current=expected("A")
                    val prevUri=save("Save previous English SRT",".previous.en.srt","English SRT saved.",previous,old.cues)
                    val jaUri=save("Save Japanese SRT",".ja.srt","SRT exported.",japanese,edited)
                    assertEquals(before,files());assertEquals(old,store.loadEnglish(p.id));assertTrue(vm.state.value.englishStale)
                    start(2);success(2)
                    val freshRows=edited.mapIndexed { index,c -> if(index==0)c.copy(text="A") else c }
                    val enUri=save("Save English SRT",".en.srt","English SRT saved.",current,freshRows)
                    val rawUri=save("Save Raw Japanese SRT",".raw.ja.srt","Raw Japanese SRT saved.",raw,original)
                    assertEquals(4,setOf(prevUri,jaUri,enUri,rawUri).size)
                    for ((uri,bytes) in listOf(prevUri to previous,jaUri to japanese,enUri to current,rawUri to raw))
                        assertArrayEquals("Independent readback after all writes: "+uri,bytes,picker.read(uri))
                    sources();assertEquals(freshRows,store.loadEnglish(p.id)?.cues);assertFalse(vm.state.value.englishStale)
                    assertFalse(vm.state.value.downloading)
                    Log.i("StudioHyLoadQA","CONTROL-EXPORT COMPLETE: same saved project; actual loader Paused then Stopped; "+
                        "previous English and edited Japanese exported; fresh CPU A/EOS retry; every provider document re-read; four distinct grants; no download.")
                } else if(mode=="stop" || duringDecode) { start(2); success(2) }
            } finally {
                if(vm.state.value.running) ins.runOnMainSync { vm.cancel() }
                listOf("tensor1","tensor2","prompt","generated").forEach(::release)
            }
        }
    }
    @Test fun stoppedNativeLoadKeepsExportedPreviousAndRetryExportsNewEnglish() = runCase("provider")
    @Test fun uninterruptedNeutralHunyuan() = runCase("control")
    @Test fun stopDuringNativeOpenThenRetry() = runCase("stop")
    @Test fun pauseBackgroundResumeEntireNativeOpen() = runCase("resume")
    @Test fun stopAlreadyPausedNativeOpen() = runCase("pausedStop")
    @Test fun existingRealDecodeControlThenRetry() = runCase("decode")
}
