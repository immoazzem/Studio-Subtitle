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
import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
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
    private fun mark(name:String,value:String=pid) {
        assertTrue(marks.mkdirs() || marks.isDirectory)
        val file=AtomicFile(File(marks,name));val out=file.startWrite()
        try { out.write((value+"\n").toByteArray(Charsets.US_ASCII));file.finishWrite(out) }
        catch (t:Throwable) {file.failWrite(out);throw t}
    }
    private fun uiEvidence(name:String,vararg fields:Pair<String,String>) {
        val json=org.json.JSONObject()
        fields.forEach{(k,v)->json.put(k,v)}
        mark(name,json.toString())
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
    @Test fun volumeWitnessAtPipelinePause(){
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
            // Capture the store that the actual selected Pipeline and its transfer backend use.
            VolumeWitness.capture(app,disk.models) { name, value -> mark(name,value) }
            mark("volume-ready")
            waitFor("host qualified the app-selected volume or explicitly stopped",120_000){
                File(marks,"allow-volume-pipeline").isFile || File(marks,"finish-volume-early").isFile
            }
            if(File(marks,"finish-volume-early").isFile) return@use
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
            mark("volume-child-paused",VolumeWitness.readAgain(app,disk.models))
            mark("http-paused")
            // Host now requires an independent ordinary app-context stage read before this PID
            // can be killed; an unqualified observer never opens the rest of the handoff.
            waitFor("independent Pause observation or literal process death",120_000){
                File(marks,"finish-volume-only").isFile
            }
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
        // The exact predecessor page still exists while the destination is dirty.
        // Its hash is not authority to retire an uncommitted successor.
        failIo{QaNativeLease.prepareRetirement(app,hash(File(bank.parentFile,"page0")))}
        assertNoRetirementReceipt()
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
            QaCleanupTrace.arm(app)
            tap("Stop")
            waitFor("real ORT termination before close"){get("before-close")==pid}
            // A stopped JNI call is not a closed native session. Try actual competing
            // admission and explicit retirement while the independent host sees both FDs held.
            failIo{QaNativeLease.prepareRetirement(app,head.key)}
            assertNoRetirementReceipt()
            ProviderPeer().use { rejectProvider(it) }
            mark("retirement-native-blocked")
            val result=get("result-"+pid).orEmpty()
            assertTrue("worker did not actually terminate the native call: "+result,result.startsWith("ORT:") && result.contains("terminat",true))
            // The independent process probes the same record lock on BOTH sides of session.close().
            waitFor("positive native close ack and descriptor release",110_000){get("after-close")==pid && !vm.state.value.running}
            assertFalse(raw.valid())
            assertTrue(vm.state.value.info.orEmpty().contains("cancelled",true));assertNull(vm.state.value.error)
            // RED control: exactly the old savedStillIntact/verifyTerminal call, on the
            // old !running predicate. Widen only the genuine final readiness holder,
            // outside the admission mutex. Do not catch an arbitrary IO/lock error.
            waitFor("actual final refresh owns its distinct generation writer",90_000){get("trace-ready-held")==pid}
            try {
                savedStillIntact()
                fail("original unsynchronized check accepted while readiness owned the job")
            } catch(expected:IOException) {
                assertEquals("Model transfer held: writer busy",expected.message)
                assertTrue(expected.stackTrace.any{
                    it.className=="com.studiosubtitle.BoundModelJob" && it.methodName=="<init>"
                })
                assertTrue(expected.stackTrace.any{
                    it.className=="com.studiosubtitle.QaNativeLease" && it.methodName=="verifyTerminal"
                })
            }
            mark("trace-red-seq",QaJobTrace.count().toString());mark("trace-red")
            // The verifier does not poll terminal authority, retry a lock, or borrow
            // the active writer. It waits for completion of the actual refresh.
            waitFor("outside observation of completed final refresh",120_000){
                get("trace-refresh-done")==pid && File(marks,"allow-trace-green").isFile
            }
            val finalState=vm.state.value
            assertFalse(finalState.running)
            assertTrue("refresh returned without verified selected models",finalState.modelsReady && finalState.speechModelsVerified)
            savedStillIntact()
            mark("trace-green-seq",QaJobTrace.count().toString());mark("trace-green")
            waitFor("independent terminal and generation-lock check",90_000){File(marks,"allow-trace-exit").isFile}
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

    // New gate: original committed bank remains selected. The later unrelated bank
    // roll experiment above is NOT called in this handoff scenario.
    private val providerName="qa-retirement-provider.bin"
    private val providerUrl="http://127.0.0.1:37371/retirement-provider"
    private val providerPayload by lazy { ByteArray(4_194_304){82.toByte()} }
    private val providerModel by lazy { StudioModels.Model(providerName,providerUrl,
        providerPayload.size.toLong(),RollingBanks.digest(providerPayload)) }
    private val providerFile get()=File(disk.models,providerName)
    private val journal get()=app.getSharedPreferences("studio_model_downloads_v1",0)
    private val dm get()=requireNotNull(app.getSystemService(DownloadManager::class.java))
    private val originalGeneration get()=UUID.fromString(selectedJob())
    private fun quietProvider() {
        requireNotNull(dm.query(DownloadManager.Query())).use {assertFalse(it.moveToFirst())}
        assertTrue(journal.all.isEmpty())
        assertFalse(providerFile.exists())
        assertTrue(disk.models.listFiles().orEmpty().none {it.name.startsWith(providerName+".")})
    }
    private fun assertNoRetirementReceipt() {
        for(name in listOf("studio-transfer-retire-permit","studio-transfer-retire-decision"))
            assertFalse("Premature durable retirement evidence: "+name,File(app.noBackupFilesDir,name).exists())
    }
    private fun transfer() {
        runBlocking { StudioModelTransfer(app,disk.models).fetch(listOf(providerModel),
            continueOnly=false,checkStop={},report={_,_->}) }
    }
    private fun rejectProvider(peer:ProviderPeer) {
        quietProvider()
        try { transfer();fail("ordinary provider transfer admitted before explicit retirement") }
        catch(expected:ExclusiveTransferSlot.Held){assertTrue(expected.message.orEmpty().isNotEmpty())}
        quietProvider()
        assertEquals("Blocked admission opened a real HTTP connection",0,peer.requests.get())
        assertNull(peer.fault.get())
    }

    @Test fun prepareRetirementAndWait(){
        checkDevice()
        assertNotEquals(pid,get("native-live"))
        val head=QaNativeLease.inspect(app)
        assertEquals(get("selected-key"),head.key);assertEquals(1L,head.epoch)
        assertEquals(QaModelCatalog.SHA,hash(bank))
        assertNoRetirementReceipt()
        savedStillIntact()
        failIo{QaNativeLease.prepareRetirement(app,"f".repeat(64))}
        assertNoRetirementReceipt()
        ProviderPeer().use { peer ->
            rejectProvider(peer)
            // Explicit prepare; no commit or provider permission granted by this step.
            val offer=QaNativeLease.prepareRetirement(app,head.key)
            assertTrue(offer.matches(Regex("[0-9a-f]{64}")))
            mark("retirement-offer",offer)
            rejectProvider(peer)
            failIo{QaNativeLease.retire(app,head.key,"0".repeat(64))}
            rejectProvider(peer)
            assertEquals(QaModelCatalog.SHA,hash(bank))
            mark("retire-prepared")
            SystemClock.sleep(90_000);fail("observer did not kill prepared retirement process")
        }
    }

    @Test fun commitRetirementAndWait(){
        checkDevice()
        assertNotEquals(pid,requireNotNull(get("retire-prepared")))
        val key=requireNotNull(get("selected-key"))
        val offer=requireNotNull(get("retirement-offer"))
        ProviderPeer().use { peer ->
            // Cold reopen itself does not retire the source or admit a provider.
            rejectProvider(peer)
            failIo{QaNativeLease.retire(app,"f".repeat(64),offer)}
            failIo{QaNativeLease.retire(app,key,"0".repeat(64))}
            rejectProvider(peer)
            mark("retire-cold-held")
            waitFor("observer verified unchanged cold prepared receipt and no provider",90_000){
                File(marks,"allow-retire-commit").isFile
            }
            QaNativeLease.retire(app,key,offer)
            QaNativeLease.retired(app,key,offer)
            assertEquals(QaModelCatalog.SHA,hash(bank))
            quietProvider()
            assertEquals(0,peer.requests.get())
            failIo{ExclusiveTransferSlot(app.noBackupFilesDir.toPath()).open(originalGeneration,OwnedFixtureWorker.SPEC).close()}
            mark("retire-committed")
            SystemClock.sleep(90_000);fail("observer did not kill explicitly committed retirement process")
        }
    }

    @Test fun coldRetiredThenProvider(){
        checkDevice()
        assertNotEquals(pid,requireNotNull(get("retire-committed")))
        val key=requireNotNull(get("selected-key"));val offer=requireNotNull(get("retirement-offer"))
        QaNativeLease.retired(app,key,offer)
        failIo{QaNativeLease.retired(app,key,"0".repeat(64))}
        failIo{ExclusiveTransferSlot(app.noBackupFilesDir.toPath()).open(originalGeneration,OwnedFixtureWorker.SPEC).close()}
        quietProvider()
        // External host peer survives this default app process. The only barrier is
        // immediately after the actual enqueue returns, before its positive-ID commit.
        // No in-process server, cancellation, synthesized journal or completion callback.
        QaPreparingBoundary.arm()
        val task=FutureTask<Unit>{transfer()}
        thread(isDaemon=true,name="qa-provider-before-kill"){task.run()}
        val accepted=QaPreparingBoundary.awaitAccepted(150)
        val id=accepted.id; val token=accepted.token
        val deadline=SystemClock.elapsedRealtime()+150_000L
        var running=false
        while(SystemClock.elapsedRealtime()<deadline){
            if(task.isDone) task.get()
            assertPreparingJournal(token)
            if(soleProviderRunning(id,token)) {running=true;break}
            SystemClock.sleep(25)
        }
        assertTrue("No observed real provider transfer",running)
        assertFalse(task.isDone)
        assertEquals(UUID.fromString(token).toString(),token)
        assertPreparingJournal(token)
        assertFalse(providerFile.exists())
        assertTrue(File(disk.models,providerName+"."+token+".part").isFile)
        // The worker is still inside the old retirement admission/fences. Do not
        // synchronously enter those locks. Host probes and then kills this exact PID.
        mark("provider-id",id.toString());mark("provider-token",token);mark("provider-admitted")
        SystemClock.sleep(90_000);fail("independent live process kill was not exercised")
    }

    private fun soleProviderRunning(id:Long,token:String):Boolean {
        return requireNotNull(dm.query(DownloadManager.Query())).use { c ->
            if(!c.moveToFirst()) false else {
                assertEquals(id,c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
                assertEquals(providerUrl,c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)))
                assertEquals("Download continues if you leave the app. Ref: "+token,
                    c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION)))
                val status=c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val count=c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                if(status==DownloadManager.STATUS_RUNNING && count in 1L until providerPayload.size.toLong()) {
                    assertEquals(providerPayload.size.toLong(),c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)))
                    assertEquals(Uri.fromFile(File(disk.models,providerName+"."+token+".part")).toString(),
                        c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)))
                    assertFalse("Unexpected second provider row",c.moveToNext())
                    true
                } else {
                    assertFalse("Unexpected second provider row",c.moveToNext())
                    false
                }
            }
        }
    }

    private fun assertPreparingJournal(token:String) {
        assertEquals(mapOf(providerName to -2L,"stage:"+providerName to token,
            "request-source:"+providerName to providerUrl),journal.all)
        val xml=File(app.dataDir,"shared_prefs/studio_model_downloads_v1.xml")
        assertTrue("Missing durable PREPARING record",xml.isFile)
        val raw=xml.readText()
        val parser=android.util.Xml.newPullParser().apply{setInput(java.io.StringReader(raw))}
        var ids=0
        while(parser.next()!=org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
            if(parser.eventType==org.xmlpull.v1.XmlPullParser.START_TAG &&
                parser.name=="long" && parser.getAttributeValue(null,"name")==providerName) {
                assertEquals("Durable journal is not PREPARING","-2",parser.getAttributeValue(null,"value"))
                ids++
            }
        }
        assertEquals("Missing or duplicate durable PREPARING ID",1,ids)
        assertTrue(raw.contains(token)&&raw.contains(providerUrl))
        for(suffix in listOf(".bak",".new",".tmp")) assertFalse(File(xml.path+suffix).exists())
    }

    private fun refuseWhileProviderLive(id:Long,token:String,expectedStored:Long=id) {
        failIo{ExclusiveTransferSlot(app.noBackupFilesDir.toPath()).open(originalGeneration,OwnedFixtureWorker.SPEC).close()}
        failIo{StudioModelAdmission(app,disk.models).acquireOwned(OwnedFixtureWorker.SPEC)}
        try { transfer();fail("duplicate neutral provider transfer admitted while first is running") }
        catch(expected:ExclusiveTransferSlot.Held){assertTrue(expected.message.orEmpty().isNotEmpty())}
        assertEquals(expectedStored,journal.getLong(providerName,-1))
        assertEquals(token,journal.getString("stage:"+providerName,null))
        assertFalse(providerFile.exists())
    }
    @Test fun continueRetiredSuccessorAfterKill(){
        checkDevice()
        assertNotEquals(pid,requireNotNull(get("provider-admitted")))
        val key=requireNotNull(get("selected-key"));val offer=requireNotNull(get("retirement-offer"))
        val id=requireNotNull(get("provider-id")).toLong();val token=requireNotNull(get("provider-token"))
        val stage=File(disk.models,providerName+"."+token+".part")
        val bankInode=Os.stat(bank.path).st_ino
        assertPreparingJournal(token)
        assertTrue(soleProviderRunning(id,token))
        val rawPreparing=File(app.dataDir,"shared_prefs/studio_model_downloads_v1.xml").readBytes()
        // Existing continuation's ordinary legacy entry is still held. No broadening
        // the old route, no new enqueue or restore; preserve the exact issued row.
        try { runBlocking { StudioModelTransfer(app,disk.models).fetch(listOf(providerModel),
            continueOnly=true,checkStop={},report={_,_->}) };fail("old continue-only guard unexpectedly admitted") }
        catch(expected:ExclusiveTransferSlot.Held){assertTrue(expected.message.orEmpty().isNotEmpty())}
        // The special candidate cannot become a fresh enqueue or observe another pin.
        failIo{runBlocking { StudioModelTransfer(app,disk.models).fetch(listOf(providerModel),
            continueOnly=false,qaColdSuccessor=true,checkStop={},report={_,_->}) }}
        failIo{runBlocking { StudioModelTransfer(app,disk.models).fetch(listOf(providerModel.copy(sha="0".repeat(64))),
            continueOnly=true,qaColdSuccessor=true,checkStop={},report={_,_->}) }}
        refuseWhileProviderLive(id,token,-2L)
        // Preview requalifies the actual retirement handoff without settling the
        // PREPARING ID. Cursor-projection negatives must also be strictly read-only.
        QaSuccessorContinuation.assertPreparingRefusals(app,disk.models)
        val stale=QaSuccessorContinuation.enter()
        val staleGrant=try {
            val preview=StudioModelAdmission(app,disk.models).qaPreviewPreparing(stale)
            assertEquals(id,preview.id);assertEquals(token,preview.token)
            QaSuccessorContinuation.checkCurrent(app,disk.models,stale,preview)
            failIo{QaSuccessorContinuation.checkSelection(app,disk.models,stale,preview,id+1,token)}
            failIo{QaSuccessorContinuation.checkSelection(app,disk.models,stale,preview,id,
                UUID.fromString(token).let{UUID(it.mostSignificantBits,it.leastSignificantBits xor 1L).toString()})}
            preview
        } finally { QaSuccessorContinuation.leave(stale) }
        assertPreparingJournal(token)
        assertArrayEquals(rawPreparing,File(app.dataDir,"shared_prefs/studio_model_downloads_v1.xml").readBytes())
        assertTrue(soleProviderRunning(id,token))
        // No app.studio or vm access above: the actual app's lazy ViewModel has not
        // initialized. Both ordinary legacy and wrong identity remain closed.
        uiEvidence("cold-before-ui-evidence","pid" to pid,"phase" to "cold-before-ui","watcher" to "absent")
        mark("cold-successor-held")
        val hostDeadline=SystemClock.elapsedRealtime()+90_000L
        while(!File(marks,"allow-successor-observe").isFile && SystemClock.elapsedRealtime()<hostDeadline)
            SystemClock.sleep(12)
        assertTrue("Host did not qualify PREPARING journal before Activity",File(marks,"allow-successor-observe").isFile)
        assertPreparingJournal(token)
        // This is the only positive cold entry: real Activity launch, then regular
        // Pipeline tab. ViewModel.init restores the normal watcher automatically.
        // Never directly call a positive fetch from this test.
        ActivityScenario.launch(MainActivity::class.java).use {
            tap("Pipeline")
            show("STUDIO SUBTITLE / SETTINGS")
            show("Downloading qa-retirement-provider")
            show("Stop downloads")
            val observed=vm.state.value
            assertEquals(id,journal.getLong(providerName,-1))
            assertTrue(soleProviderRunning(id,token))
            assertTrue(observed.downloading)
            assertEquals("Downloading qa-retirement-provider",observed.stage)
            val fraction=requireNotNull(observed.progress)
            assertTrue(fraction>0f && fraction<=589824f/4194304f)
            // Competing *exact* observer refused at process lease before acquiring
            // old-generation proof or touching existing row. Stale owner cannot
            // release the active watcher or validate the prior grant.
            failIo{QaSuccessorContinuation.leave(stale)}
            failIo{QaSuccessorContinuation.checkCurrent(app,disk.models,stale,staleGrant)}
            try {
                runBlocking { StudioModelTransfer(app,disk.models).fetch(listOf(providerModel),
                    continueOnly=true,qaColdSuccessor=true,checkStop={},report={_,_->}) }
                fail("a competing observer acquired the exact active successor")
            } catch(expected:ExclusiveTransferSlot.Held){assertTrue(expected.message.orEmpty().isNotEmpty())}
            refuseWhileProviderLive(id,token)
            uiEvidence("cold-ui-observing-evidence","pid" to pid,"phase" to "pipeline-auto",
                "row" to id.toString(),"token" to token,"label" to observed.stage,"progress" to fraction.toString(),
                "stop" to "visible","competitor" to "held","stale_owner" to "held")
            mark("cold-successor-observing")
            waitFor("ordinary ViewModel watcher settled original row",120_000){!vm.state.value.downloading}
            val finished=vm.state.value
            assertNull(finished.error)
            val ready=finished.jobTrace.single{it.label=="qa-retirement-provider is ready"}
            val labels=finished.jobTrace.map{it.label}
            assertTrue(labels.indexOf("Downloading qa-retirement-provider") in 0 until labels.indexOf("Verifying qa-retirement-provider"))
            assertTrue(labels.indexOf("Verifying qa-retirement-provider") in 0 until labels.indexOf(ready.label))
            waitFor("settled UI removed Stop downloads"){!visible("Stop downloads")}
            mark("cold-ui-job-trace",org.json.JSONArray(labels).toString())
            uiEvidence("cold-ui-after-evidence","pid" to pid,"phase" to "pipeline-settled",
                "downloading" to finished.downloading.toString(),"error" to "none","ready_label" to ready.label)
        }
        assertArrayEquals(providerPayload,providerFile.readBytes())
        assertFalse(stage.exists());assertTrue(journal.all.isEmpty())
        requireNotNull(dm.query(DownloadManager.Query().setFilterById(id))).use{assertFalse(it.moveToFirst())}
        assertEquals(bankInode,Os.stat(bank.path).st_ino)
        assertEquals(QaModelCatalog.SHA,hash(bank))
        QaNativeLease.retired(app,key,offer)
        failIo{ExclusiveTransferSlot(app.noBackupFilesDir.toPath()).open(originalGeneration,OwnedFixtureWorker.SPEC).close()}
        mark("provider-complete")
        Log.i("QaNativeLease","Cold continuation observed original provider ID="+id+" staged token="+token+
            ", exact 4194304-byte provider install verified; no changed original bank.")
    }

    /** Original negative controls for before a committed retirement.
     * Never open a second server while the independent successor peer is alive. */
    private inner class ProviderPeer:Closeable {
        val requests=AtomicInteger()
        val flushed=AtomicInteger()
        val release=AtomicBoolean(false)
        val fault=AtomicReference<Throwable?>()
        private val live=AtomicBoolean(true)
        private val server=ServerSocket().apply {
            reuseAddress=true;bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),37371))
        }
        private val active=AtomicReference<Socket?>()
        private val listener=thread(isDaemon=true,name="qa-retirement-peer"){
            try {
                while(live.get()){
                    val socket=server.accept()
                    active.set(socket)
                    socket.use{serve(it)}
                    active.set(null)
                }
            }catch(t:Throwable){if(live.get())fault.compareAndSet(null,t)}
        }
        private fun serve(s:Socket){
            s.soTimeout=5000
            val input=s.getInputStream().bufferedReader(Charsets.US_ASCII)
            val line=input.readLine() ?: throw IOException("missing provider request")
            assertTrue(line.matches(Regex("GET /retirement-provider HTTP/1\\.[01]")))
            var consumed=0
            while(true){
                val header=input.readLine() ?: throw IOException("truncated provider request")
                consumed+=header.length
                assertTrue(consumed<=16384)
                if(header.isEmpty())break
                assertFalse("unexpected provider range",header.startsWith("Range:",ignoreCase=true))
            }
            assertEquals(1,requests.incrementAndGet())
            val out=s.getOutputStream()
            out.write(("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/octet-stream\r\n"+
                "ETag: \"qa-retirement-provider-v1\"\r\nAccept-Ranges: bytes\r\nContent-Length: "+
                providerPayload.size+"\r\n\r\n").toByteArray(Charsets.US_ASCII))
            for(i in 0 until 64){
                while(live.get() && i>=9 && !release.get())SystemClock.sleep(20)
                if(!live.get())return
                out.write(providerPayload,i*65536,65536);out.flush();flushed.set((i+1)*65536)
                if(i<9)SystemClock.sleep(100)
            }
        }
        override fun close(){
            live.set(false);server.close();active.get()?.close();listener.join(6000)
            assertFalse(listener.isAlive)
        }
    }
}
