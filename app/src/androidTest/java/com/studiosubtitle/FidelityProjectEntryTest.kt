package com.studiosubtitle

import android.net.Uri
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.json.JSONObject

/** Runs in the target APK. Absent assets and success both enter through the real project UI.
 * Only synthetic or separately provisioned licensed speech; no injected inference result. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class FidelityProjectEntryTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private fun sha(s:String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun wave():ByteArray {
        val n=16000
        return ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
    }
    private fun withProject(real:Boolean=false, existing:Boolean=true, fixture:String="neutral", exercise:(StudioViewModel,StudioProject,StudioStore)->Unit) {
        val store=StudioStore(app)
        val original=File(app.cacheDir,"fidelity-${if(real) fixture else "empty"}-${existing}.wav")
        if(real) File(app.filesDir,"fidelity-test/$fixture.wav").copyTo(original,true) else original.writeBytes(wave())
        val uri=Uri.fromFile(original); val fp=store.fingerprint(uri); val mode=StudioMode.AUDIO
        val p=StudioProject(sha("$fp:0:${mode.name}"),uri.toString(), "Fidelity QA fixture",0,mode,fp,1L)
        store.save(p); original.copyTo(store.audioFile(p),true)
        val ja=listOf(Cue(80,760,"既存の字幕"));val raw=listOf(Cue(20,800,"元の字幕"));val en=listOf(Cue(80,760,"Saved edit"))
        if(existing) { store.saveCues(p.id,ja);store.saveRawJapanese(p.id,raw);store.saveEnglish(p.id,StudioEnglishTrack(studioCueFingerprint(ja),"test",0,en)) }
        fun trackBytes()=File(app.filesDir,"studio/projects").listFiles().orEmpty().filter{it.name.startsWith(p.id)}
            .associate { f ->
                val md=MessageDigest.getInstance("SHA-256")
                f.inputStream().buffered().use { input ->
                    val buf=ByteArray(32*1024)
                    while(true) { val n=input.read(buf); if(n<0)break; md.update(buf,0,n) }
                }
                f.name to (f.length() to md.digest().toList())
            }
        val before=trackBytes()
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            val vm=app.studio
            inst.runOnMainSync { vm.open(p) }
            ui.waitUntil(20_000) { vm.state.value.active==p && !vm.state.value.running }
            exercise(vm,p,store)
            assertEquals(before,trackBytes())
        }
    }
    private fun tap(existing:Boolean=true) {
        if(existing) ui.onNodeWithContentDescription("Project tools").performClick()
        val action=ui.onNodeWithText("Run Fidelity Tiny diagnostic")
        if(!existing) action.performScrollTo()
        action.performClick()
    }
    private fun waitDone(vm:StudioViewModel)=ui.waitUntil(300_000) { !vm.state.value.running }

    @Test fun missingAssetsFromNewProject() = withProject(existing=false){vm,p,store->
        tap(false);waitDone(vm)
        assertTrue(vm.state.value.error.orEmpty(),vm.state.value.error.orEmpty().contains("Missing Fidelity Tiny QA files: encoder.onnx"))
        assertNull(StudioFidelityProjectHistory.read(store.fidelityQaRoot(),p.id))
    }
    @Test fun wrongGraphFromSavedEditorKeepsAllTracks() = withProject{vm,p,store->
        // This method runs before provisioning; populate controlled invalid files, never replace a real one.
        val dir=File(app.filesDir,"fidelity-tiny-models");check(!dir.exists());check(dir.mkdir())
        try {
            listOf("encoder.onnx","decoder.onnx","alignment.onnx","multilingual.tiktoken","cmvn.ark","firered-offline.onnx")
                .forEach{File(dir,it).writeText("bad")}
            tap();waitDone(vm)
            assertTrue(vm.state.value.error.orEmpty(),vm.state.value.error.orEmpty().contains("checksum mismatch"))
            assertNull(StudioFidelityProjectHistory.read(store.fidelityQaRoot(),p.id))
        } finally { dir.deleteRecursively() }
    }
    @Test fun realSeparateGraphsAndCancellationKeepAllTracks()=withProject(real=true){vm,p,store->
        tap();waitDone(vm)
        assertNull(vm.state.value.error,vm.state.value.error)
        assertNotNull(vm.state.value.fidelityTinyQa)
        val history=File(store.fidelityQaRoot(),"${p.id}.fidelity-tiny.json")
        val prior=history.readBytes()
        val doc=JSONObject(prior.toString(Charsets.UTF_8)); assertFalse(doc.getBoolean("export"))
        val cues=doc.getJSONArray("cues");val groups=doc.getJSONArray("rawGroups")
        assertEquals(1,doc.getInt("scenes"));assertEquals(2,groups.length());assertEquals(2,cues.length())
        var ids=0
        for(i in 0 until groups.length()) {
            val segs=groups.getJSONObject(i).getJSONArray("segments")
            for(j in 0 until segs.length()) ids+=segs.getJSONObject(j).getJSONArray("tokens").length()
        }
        assertTrue("Raw word evidence absent from real project diagnostic", groups.getJSONObject(0).getJSONArray("segments").getJSONObject(0).has("words"))
        assertEquals(54,ids);assertEquals(8980L,cues.getJSONObject(1).getLong("endMs"))
        for(i in 0 until cues.length()){
            val cue=cues.getJSONObject(i);assertTrue(cue.getString("text").isNotBlank())
            assertTrue(cue.getLong("startMs") in 0 until cue.getLong("endMs") && cue.getLong("endMs")<=9000)
        }
        tap()
        ui.waitUntil(20_000){vm.state.value.stage.startsWith("Running Fidelity Tiny") && vm.state.value.running}
        inst.runOnMainSync { vm.cancel() }
        waitDone(vm)
        assertTrue(vm.state.value.info.orEmpty(),vm.state.value.info.orEmpty().contains("Cancelled"))
        assertArrayEquals(prior,history.readBytes())
        android.util.Log.i("FidelityQa","Android project completed 2 groups, 54 committed IDs, 2 original-clock cues; rerun cancelled, prior diagnostic and tracks retained.")
    }

    @Test fun heldoutFromSavedProject()=withProject(real=true,fixture="heldout"){vm,p,store->
        assertEquals(0,app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_LARGE_HEAP)
        tap()
        ui.waitUntil(1_200_000) { !vm.state.value.running }
        assertNull(vm.state.value.error,vm.state.value.error)
        val history=File(store.fidelityQaRoot(),"${p.id}.fidelity-tiny.json")
        assertNotNull(StudioFidelityProjectHistory.read(store.fidelityQaRoot(),p.id))
        val doc=JSONObject(history.readText())
        assertEquals(1_512_000,doc.getInt("sourceSamples"))
        assertFalse(doc.getBoolean("export"))
        // Transport only AFTER a real saved project job. The app never receives gold words, cuts or captions.
        val dir=File(app.filesDir,"fidelity-test")
        history.copyTo(File(dir,"heldout-actual.json"),true)
        // A stopped second attempt may not overwrite the previous bounded, private diagnostic.
        val prior=history.readBytes()
        tap()
        ui.waitUntil(20_000){vm.state.value.stage.startsWith("Running Fidelity Tiny") && vm.state.value.running}
        inst.runOnMainSync{vm.cancel()}
        waitDone(vm)
        assertTrue(vm.state.value.info.orEmpty(),vm.state.value.info.orEmpty().contains("Cancelled"))
        assertArrayEquals(prior,history.readBytes())
        android.util.Log.i("FidelityQa","94.5s project action completed; recomputing cancelled, previous diagnostic and original tracks retained. Java heap limit bytes="+Runtime.getRuntime().maxMemory())
    }
}
