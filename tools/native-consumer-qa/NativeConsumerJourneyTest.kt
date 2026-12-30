package com.studiosubtitle

import android.app.DownloadManager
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
    private val ownerPrefs get()=app.getSharedPreferences("studio_owned_fixture_qa",0)
    private val prefix=8193L
    private val bank get()=File(app.noBackupFilesDir,"studio-epoch-banks/bank1")
    private fun get(name:String)=File(marks,name).takeIf{it.isFile}?.readText()?.trim()
    private fun mark(name:String) {
        assertTrue(marks.mkdirs() || marks.isDirectory)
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
    private fun visible(name:String)=runCatching{ui.onNodeWithText(name).assertIsDisplayed()}.isSuccess
    private fun show(name:String)=waitFor("visible Pipeline control: "+name,25_000){visible(name)}
    private fun committed(n:Long)=show("Committed: $n / ${QaModelCatalog.SIZE} bytes")
    private fun initialTransferPrefs() {
        // The StudioApplication ViewModel is lazy. Arm only this disposable transfer
        // and persist the selected detector's normal preset before Activity launch.
        assertTrue(ownerPrefs.edit().putBoolean("selected",true).commit())
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
        assertTrue(app.getSharedPreferences("studio_engine",0).edit().putString("preset",preset.name).commit())
    }
    private fun selectedJob()=requireNotNull(ownerPrefs.getString("generation",null))
    private fun checkNoDetectorOrLegacyRows() {
        assertFalse("Unexpected installed detector",File(disk.models,preset.detector.name).exists())
        assertFalse("Unexpected legacy detector",File(disk.legacyModels,preset.detector.name).exists())
        assertFalse("Separate detector fixture is forbidden",File(app.noBackupFilesDir,"qa-native-terminal").exists())
        assertFalse("Host must not stage the full detector",File(src,"detector.onnx").exists())
        val dm=requireNotNull(app.getSystemService(DownloadManager::class.java))
        requireNotNull(dm.query(DownloadManager.Query())).use{assertFalse(it.moveToFirst())}
        assertTrue(app.getSharedPreferences("studio_model_downloads_v1",0).all.isEmpty())
    }
    private fun checkNotReady() {
        assertEquals(preset,vm.state.value.preset)
        waitFor("readiness refresh recognizes only missing detector"){vm.state.value.speechDownloadBytes==QaModelCatalog.SIZE}
        assertFalse("Without a committed, verified bank the detector must not be ready",vm.state.value.modelsReady)
        checkNoDetectorOrLegacyRows()
    }
    private fun armUnusedGenerator() {
        File(src,"unused-generator").copyTo(File(disk.models,preset.model.name))
        assertEquals(preset.model.sha,hash(File(disk.models,preset.model.name)))
    }

    private fun failIo(action:()->Unit) {
        try { action(); fail("unqualified action unexpectedly succeeded") } catch(expected:IOException) { }
    }
    private fun prepareProject() {
        checkNoDetectorOrLegacyRows()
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
        checkNoDetectorOrLegacyRows()
        assertEquals(64,QaNativeLease.verifyTerminal(app).length)
        assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
    }
    @Test fun pauseHttpAndWait(){
        checkDevice()
        assertEquals(24607L,QaModelCatalog.SIZE)
        assertNull(ownerPrefs.getString("generation",null))
        initialTransferPrefs()
        armUnusedGenerator()
        checkNoDetectorOrLegacyRows()
        failIo{QaNativeLease.verifyTerminal(app)}
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("Pipeline")
            show("STUDIO SUBTITLE / SETTINGS");show("Local QA model selected")
            show("Ready to download");committed(0L)
            checkNotReady()
            tap("Download selected models")
            show("Receiving QA model")
            waitFor("actual HTTP prefix buffered") { vm.ownedBufferedForQa()==prefix }
            committed(0L);show("Pause download")
            tap("Pause download")
            show("Paused QA model");committed(prefix);show("Resume download")
            QaNativeLease.recordRequested(app)
            assertEquals(selectedJob(),get("selected-job"))
            failIo{QaNativeLease.verifyTerminal(app)}
            checkNotReady()
            assertFalse(bank.exists())
            mark("http-paused")
            SystemClock.sleep(90_000);fail("observer did not kill acknowledged paused HTTP process")
        }
    }
    @Test fun resumeHttpAndKillTerminalCopy(){
        checkDevice()
        assertNotEquals(pid,requireNotNull(get("http-paused")))
        val job=selectedJob()
        assertEquals(job,get("selected-job"));assertTrue(ownerPrefs.getBoolean("selected",false))
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("Pipeline")
            show("STUDIO SUBTITLE / SETTINGS")
            show("Paused QA model");committed(prefix);show("Resume download")
            checkNotReady();failIo{QaNativeLease.verifyTerminal(app)}
            assertFalse(bank.exists())
            mark("cold-paused")
            waitFor("host observed unchanged closed SQLite and zero new GETs",90_000){File(marks,"allow-http-resume").isFile}
            tap("Resume download")
            // The peer may complete before the transient Resuming label is visible.
            show("Verified QA model");committed(QaModelCatalog.SIZE)
            assertEquals(job,selectedJob());assertEquals(job,get("selected-job"))
            assertEquals(64,QaNativeLease.verifyTerminal(app).length)
            assertTrue(QaNativeLease.rejectWrongJob(app))
            checkNotReady()
            assertFalse(bank.exists())
            QaNativeLease.dirtyAndHold(app)
            fail("observer did not kill partial terminal bank copy")
        }
    }
    @Test fun recoverAndStopRealDetector(){
        checkDevice()
        assertNotEquals(pid,get("writer-active"))
        // Disable only the disposable transfer-panel route before constructing the
        // lazy VM. Keep the exact job locator and durable owner/receipt intact.
        val job=selectedJob()
        assertEquals(job,get("selected-job"))
        assertTrue(ownerPrefs.edit().putBoolean("selected",false).commit())
        assertEquals(job,selectedJob())
        assertEquals(128L,bank.length());assertEquals(64,QaNativeLease.verifyTerminal(app).length)
        assertTrue(QaNativeLease.rejectWrongJob(app))
        QaNativeLease.withBanks(app){ b ->
            val pending=b.pending();failIo{b.inspect()};failIo{b.open().use{}}
            assertEquals(pending,b.pending())
        }
        val head=QaNativeLease.retry(app)
        assertEquals(1L,head.epoch);assertEquals(QaModelCatalog.SHA,hash(bank))
        QaNativeLease.withBanks(app){ b ->
            failIo{b.pending()}
            var opened=false
            failIo{b.openNative("0".repeat(64),QaNativeLease.pin(),RollingBanks.NativeOpen<RollingBanks.NativeFile>{opened=true;throw IOException("unexpected opener")})}
            failIo{b.openNative(head.key,RollingBanks.Pin(QaModelCatalog.SIZE,"0".repeat(64)),RollingBanks.NativeOpen<RollingBanks.NativeFile>{opened=true;throw IOException("unexpected opener")})}
            assertFalse("wrong ticket/pin should never expose the active pathname",opened)
        }
        assertTrue(QaNativeLease.wrongFdRefused(app,head.key))
        prepareProject()
        File(marks,"gate-close").writeText(pid)
        ActivityScenario.launch(MainActivity::class.java).use {
            runFromSavedProject()
            val raw=QaNativeLease.heldFd().fileDescriptor
            assertTrue(QaNativeLease.rejectPrematureClose())
            assertTrue(QaNativeLease.writerRefused(app,head.key))
            assertTrue(QaNativeLease.jobWriterRefused(app))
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
        assertEquals(head.key,QaNativeLease.inspect(app).key);assertEquals(QaModelCatalog.SHA,hash(bank))
        assertTrue(File(marks,"gate-close").delete())
        Log.i("QaNativeLease","Stop observed native termination, real session.close returned, verifier FD closed; edited track intact.")
    }
    @Test fun killReaderInNative(){
        checkDevice()
        assertNotEquals(pid,get("native-live"));assertNotEquals(pid,get("writer-active"))
        val head=QaNativeLease.inspect(app);assertEquals(get("selected-key"),head.key)
        ActivityScenario.launch(MainActivity::class.java).use {
            runFromSavedProject()
            assertTrue(QaNativeLease.writerRefused(app,head.key))
            assertTrue(QaNativeLease.jobWriterRefused(app))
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
        assertEquals(QaModelCatalog.SHA,hash(bank));assertEquals(64,QaNativeLease.verifyTerminal(app).length)
        val first=QaNativeLease.inspect(app);assertEquals(get("selected-key"),first.key)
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
        assertEquals(first.key,QaNativeLease.inspect(app).key)
        val second=QaNativeLease.roll(app,first.key,1);assertEquals(2L,second.epoch)
        assertEquals(inode,Os.stat(bank.path).st_ino);assertEquals(QaModelCatalog.SHA,hash(bank))
        mark("rolled-once");waitFor("independent middle-bank readback",70_000){File(marks,"allow-roll-second").isFile}
        failIo{QaNativeLease.roll(app,first.key,2)}
        val third=QaNativeLease.roll(app,second.key,2);assertEquals(3L,third.epoch)
        assertEquals(inode,Os.stat(bank.path).st_ino);assertNotEquals(QaModelCatalog.SHA,hash(bank))
        assertEquals(third.pin.sha,hash(bank));assertEquals(64,QaNativeLease.verifyTerminal(app).length)
        assertEquals(third.key,QaNativeLease.inspect(app).key)
        Log.i("QaNativeLease","Cold real inference returned 1500 expected logits; only second post-close roll rewrote the formerly leased inode "+inode+".")
    }
}
