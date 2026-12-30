package com.studiosubtitle

import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.*
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.IOException
import android.util.AtomicFile
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Disposable only. The app's actual saved WAV, Chronos worker, Pipeline Stop and native
 * OrtSession boundary are exercised. Neither cancellation nor inference results are replaced. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NativeConsumerJourneyTest {
    @get:Rule val ui=createEmptyComposeRule()
    private val ins get()=InstrumentationRegistry.getInstrumentation()
    private val app get()=ins.targetContext.applicationContext as StudioApplication
    private val vm get()=app.studio
    private val disk get()=StudioStore(app)
    private val pid get()=Process.myPid().toString()
    private val src get()=File(app.cacheDir,"whisperseg-stop-qa")
    private val marks get()=File(app.cacheDir,"lease-qa")
    private val preset get()=StudioPreset.ChronosAnimeWhisperSeg
    private val original get()=File(app.noBackupFilesDir,"qa-native-terminal")
    private val bank get()=File(app.noBackupFilesDir,"studio-epoch-banks/bank1")
    private fun get(name:String)=File(marks,name).takeIf{it.isFile}?.readText()?.trim()
    private fun mark(name:String) {
        val file=AtomicFile(File(marks,name));val out=file.startWrite()
        try { out.write((pid+"\n").toByteArray(Charsets.US_ASCII));file.finishWrite(out) }
        catch (t:Throwable) {file.failWrite(out);throw t}
    }
    private fun hash(f:File)=RollingBanks.digest(f.readBytes())
    private fun waitFor(label:String,ms:Long=60_000L,test:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+ms
        while(!test()){
            if(SystemClock.elapsedRealtime()>=end) throw AssertionError("Waiting for "+label+"; job="+vm.state.value.jobControl+
                "; stage="+vm.state.value.stage+"; error="+vm.state.value.error+"; result="+get("result-"+pid))
            SystemClock.sleep(12)
        }
    }
    private fun checkDevice() {
        assertEquals(35,Build.VERSION.SDK_INT);assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        assertEquals(QaModelCatalog.SHA,preset.detector.sha);assertEquals(QaModelCatalog.SIZE,preset.detector.bytes)
    }
    private fun nativeRunning():Boolean {
        val threadId=get("run-"+pid)?.toLongOrNull() ?: return false
        if(get("result-"+pid)!=null) return false
        return Thread.getAllStackTraces().any { (t,st) ->
            t.id==threadId && st.any { f-> f.isNativeMethod && f.className=="ai.onnxruntime.OrtSession" && f.methodName=="run" }
        }
    }
    private fun tap(name:String)=ui.onNodeWithText(name).performClick()
    private fun failIo(action:()->Unit) {
        try { action(); fail("unqualified action unexpectedly succeeded") } catch(expected:IOException) { }
    }
    private fun prepareProject() {
        // A same-length, deliberately WRONG installed detector is a negative control:
        // accidental fallback to the normal installed location cannot yield this graph.
        File(disk.models,preset.detector.name).writeBytes(ByteArray(QaModelCatalog.SIZE.toInt()))
        File(src,"unused-generator").copyTo(File(disk.models,preset.model.name))
        assertNotEquals(QaModelCatalog.SHA,hash(File(disk.models,preset.detector.name)))
        assertEquals(preset.model.sha,hash(File(disk.models,preset.model.name)))
        val wav=File(src,"silence.wav");assertEquals(16000L,StudioMedia.wavSampleCount(wav))
        val p=StudioProject("lease-neutral",Uri.fromFile(wav).toString(),"Neutral fixture.wav",0,StudioMode.AUDIO,"neutral-lease",1L)
        disk.save(p);wav.copyTo(disk.audioFile(p))
        disk.saveCues(p.id,listOf(Cue(140,750,"Neutral previous edit.","007")),true)
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
        assertTrue(app.getSharedPreferences("studio_engine",0).edit().putString("preset",preset.name).commit())
    }
    private fun runFromSavedProject() {
        if(vm.state.value.preset!=preset) ins.runOnMainSync { vm.setPreset(preset) }
        waitFor("normal saved project and two selected files"){vm.state.value.modelsReady && vm.state.value.projects.any{it.id=="lease-neutral"}}
        ui.onNodeWithContentDescription("Open latest project").performClick()
        waitFor("saved editor"){vm.state.value.active?.id=="lease-neutral" && !vm.state.value.running}
        ui.onNodeWithContentDescription("Project tools").performClick()
        tap("Transcribe again");tap("Run again");tap("Pipeline")
        waitFor("real native OrtSession.run on its observed worker"){nativeRunning()}
        val st=Os.fstat(QaNativeLease.heldFd().fileDescriptor);val named=Os.stat(bank.path)
        assertEquals(named.st_dev,st.st_dev);assertEquals(named.st_ino,st.st_ino);assertEquals(QaModelCatalog.SIZE,st.st_size)
        assertEquals(QaModelCatalog.SHA,hash(bank))
        assertEquals(QaModelCatalog.SHA,QaNativeLease.heldTicket().pin.sha)
        assertEquals(get("selected-key"),QaNativeLease.heldTicket().key)
    }
    private fun savedStillIntact() {
        val project=disk.projects().single{it.id=="lease-neutral"}
        assertEquals(hash(File(src,"silence.wav")),hash(disk.audioFile(project)))
        assertEquals(listOf(Cue(140,750,"Neutral previous edit.","007")),disk.loadCues(project.id))
        assertNotEquals(QaModelCatalog.SHA,hash(File(disk.models,preset.detector.name)))
        assertEquals(QaModelCatalog.SHA,hash(original))
        assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
    }
    @Test fun killWriterDuringTerminalCopy(){
        checkDevice()
        QaNativeLease.dirtyAndHold(app)
        fail("observer did not kill partial writer")
    }
    @Test fun recoverAndStopRealDetector(){
        checkDevice()
        assertNotEquals(pid,get("writer-active"))
        val b=QaNativeLease.banks(app)
        assertEquals(128L,bank.length());assertEquals(QaModelCatalog.SHA,hash(original))
        val pending=b.pending();failIo{b.inspect()};failIo{b.open().use{}}
        assertEquals(pending,b.pending())
        val head=QaNativeLease.retry(app)
        assertEquals(1L,head.epoch);assertEquals(QaModelCatalog.SHA,hash(bank))
        failIo{b.pending()}
        var opened=false
        failIo{b.openNative("0".repeat(64),QaNativeLease.pin(),RollingBanks.NativeOpen<RollingBanks.NativeFile>{opened=true;throw IOException("unexpected opener")})}
        failIo{b.openNative(head.key,RollingBanks.Pin(QaModelCatalog.SIZE,"0".repeat(64)),RollingBanks.NativeOpen<RollingBanks.NativeFile>{opened=true;throw IOException("unexpected opener")})}
        assertFalse("wrong ticket/pin should never expose the active pathname",opened)
        prepareProject()
        File(marks,"gate-close").writeText(pid)
        ActivityScenario.launch(MainActivity::class.java).use {
            runFromSavedProject()
            val raw=QaNativeLease.heldFd().fileDescriptor
            assertTrue(QaNativeLease.rejectPrematureClose())
            assertTrue(QaNativeLease.writerRefused(app,head.key))
            assertTrue("writer refusal occurred too late",nativeRunning());mark("native-live")
            tap("Stop")
            waitFor("real ORT termination before close"){get("before-close")==pid}
            val result=get("result-"+pid).orEmpty()
            assertTrue("worker did not actually terminate the native call: "+result,result.startsWith("ORT:") && result.contains("terminat",true))
            // The independent process probes the same record lock on BOTH sides of session.close().
            waitFor("positive native close ack and descriptor release",110_000){get("after-close")==pid && !vm.state.value.running}
            assertFalse(raw.valid())
            assertTrue(vm.state.value.info.orEmpty().contains("cancelled",true));assertNull(vm.state.value.error)
            savedStillIntact()
        }
        assertEquals(head.key,b.inspect().key);assertEquals(QaModelCatalog.SHA,hash(bank))
        assertTrue(File(marks,"gate-close").delete())
        Log.i("QaNativeLease","Stop observed native termination, real session.close returned, verifier FD closed; edited track intact.")
    }
    @Test fun killReaderInNative(){
        checkDevice()
        assertNotEquals(pid,get("native-live"));assertNotEquals(pid,get("writer-active"))
        val head=QaNativeLease.banks(app).inspect();assertEquals(get("selected-key"),head.key)
        ActivityScenario.launch(MainActivity::class.java).use {
            runFromSavedProject()
            assertTrue(QaNativeLease.writerRefused(app,head.key))
            assertTrue("observer may only kill while JNI is active",nativeRunning())
            mark("kill-active")
            SystemClock.sleep(45_000);fail("observer did not kill native reader")
        }
    }
    @Test fun coldReopenThenReplace(){
        checkDevice()
        val killed=requireNotNull(get("kill-active"));assertNotEquals(pid,killed)
        assertNull("killed native call must not have returned",get("result-"+killed))
        assertNotEquals(killed,get("before-close"));assertNotEquals(killed,get("after-close"))
        assertEquals(QaModelCatalog.SHA,hash(bank));assertEquals(QaModelCatalog.SHA,hash(original))
        val b=QaNativeLease.banks(app);val first=b.inspect();assertEquals(get("selected-key"),first.key)
        val inode=Os.stat(bank.path).st_ino
        ActivityScenario.launch(MainActivity::class.java).use {
            runFromSavedProject();val raw=QaNativeLease.heldFd().fileDescriptor
            waitFor("normal native result and cleanup",120_000){!vm.state.value.running && get("result-"+pid)=="RETURNED"}
            assertEquals(pid,get("after-close"));assertFalse(raw.valid())
            // Exact one-second digital silence gives -1.5 normalized log-mels. Every logit
            // in the real output is -41.5; float32 addition of 1e-7 cannot move that value.
            assertEquals("1500 -41.5 -41.5",get("logits-"+pid))
            assertTrue(vm.state.value.error.orEmpty().startsWith("No Japanese lines were recognized."))
            savedStillIntact()
        }
        assertEquals(first.key,b.inspect().key)
        val second=QaNativeLease.roll(app,first.key,1);assertEquals(2L,second.epoch)
        assertEquals(inode,Os.stat(bank.path).st_ino);assertEquals(QaModelCatalog.SHA,hash(bank))
        mark("rolled-once");waitFor("independent middle-bank readback",70_000){File(marks,"allow-roll-second").isFile}
        failIo{QaNativeLease.roll(app,first.key,2)}
        val third=QaNativeLease.roll(app,second.key,2);assertEquals(3L,third.epoch)
        assertEquals(inode,Os.stat(bank.path).st_ino);assertNotEquals(QaModelCatalog.SHA,hash(bank))
        assertEquals(third.pin.sha,hash(bank));assertEquals(QaModelCatalog.SHA,hash(original))
        assertEquals(third.key,b.inspect().key)
        Log.i("QaNativeLease","Cold real inference returned 1500 expected logits; only second post-close roll rewrote the formerly leased inode "+inode+".")
    }
}
