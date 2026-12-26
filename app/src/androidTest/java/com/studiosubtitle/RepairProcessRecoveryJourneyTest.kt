package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.util.Log
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Two instrumentations, two actual app processes. The host gate, not this app, owns the HTTP server.
 * The test never starts a product transfer or observer directly or writes their tracking records. */
@RunWith(AndroidJUnit4::class)
class RepairProcessRecoveryJourneyTest : RepairScreenFixture() {
    private val case get()=InstrumentationRegistry.getArguments().getString("repairDeathCase").orEmpty()
    private val translation get()=case.startsWith("translator")
    private val pin get()=if(translation) StudioTranslationModel.file else StudioModels.speech
    private val path get()=if(translation) "/translator" else "/speech"
    private val dm get()=app.getSystemService(DownloadManager::class.java)
    private val prefs get()=app.getSharedPreferences("studio_model_downloads_v1",Context.MODE_PRIVATE)
    private val target get()=File(store.models,pin.name)
    private fun cache(n:String)=File(app.cacheDir,"repair-qa-"+n)
    private fun inode(f:File)=Os.lstat(f.path).st_ino
    private fun good()=ByteArray(pin.bytes.toInt()).also{it.fill((if(translation) 84 else 83).toByte())}
    private fun old()=good().also{it[it.lastIndex]=1}
    private fun other()=good().also{it[0]=2}
    private fun http(endpoint:String)=URL("http://127.0.0.1:37371/qa-"+endpoint).openConnection().apply {
        connectTimeout=2000;readTimeout=5000
    }.getInputStream().bufferedReader().use{it.readText()}
    private fun requests()=http("count").lineSequence().filter{it.isNotEmpty()}.toList()
    private fun hash(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    private fun source()=File(app.cacheDir,"Model recovery.wav")
    private fun project()=StudioProject("repair-recovery",Uri.fromFile(source()).toString(),source().name,0,StudioMode.AUDIO,"recovery-fixture",1)
    private fun audio():ByteArray {
        val n=16000
        return ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
    }
    private fun metadataFiles():List<File> {
        val p=project();val base=File(app.filesDir,"studio/projects");val tracks=StudioMediaResultFiles(base).current(p.id)
        return listOf(File(base,p.id+".json"),tracks.raw,tracks.edited,File(base,p.id+".en.cues"),source(),store.audioFile(p),
            File(store.models,StudioModels.vad.name)) + if(translation) listOf(File(store.models,StudioModels.speech.name)) else emptyList()
    }
    private fun snapshot()=metadataFiles().joinToString("\n"){hash(it.readBytes())}
    private fun kept(){
        assertEquals(cache("project").readText(),snapshot())
        assertEquals(edited,store.loadCues(project().id));assertEquals(english,store.loadEnglish(project().id))
        assertEquals(project(),store.projects().single{it.id==project().id})
    }
    private fun damage()=if(translation) vm.state.value.translationModelDamaged else pin.name in vm.state.value.damagedSpeechModels
    private data class Row(val id:Long,val status:Int,val local:String,val reason:Int)
    private fun rows():List<Row> {
        val all=mutableListOf<Row>()
        dm.query(DownloadManager.Query()).use { c->
            while(c.moveToNext()) if(c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))==pin.url)
                all+=Row(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)),c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)).orEmpty(),c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
        };return all
    }
    private fun fixture() {
        assumeTrue(case in setOf("speech-done","translator-live","speech-changed","translator-valid","speech-http","translator-body","enqueue-gap","enqueue-changed","enqueue-http","enqueue-removed","before-enqueue"))
        assertEquals("http://127.0.0.1:37371"+path,pin.url)
        assertTrue(pin.bytes in 100_000L..4_194_304L)
    }
    @Test fun startInEditorAndHoldForHostForceStop() {
        fixture()
        // Clearing package data does not necessarily clear DownloadProvider's independent DB.
        // Clean only this isolated emulator's exact synthetic loopback source between cases.
        val prior=rows().map{it.id};if(prior.isNotEmpty()) dm.remove(*prior.toLongArray())
        require(rows().isEmpty()){"Prior synthetic OS rows were not cleared: "+rows()}
        target.writeBytes(old());File(store.models,StudioModels.vad.name).writeBytes(ByteArray(4*1024*1024){86})
        if(translation) File(store.models,StudioModels.speech.name).writeBytes(ByteArray(4*1024*1024){83})
        source().writeBytes(audio());val p=project()
        store.save(p);store.audioFile(p).writeBytes(audio());store.saveRawJapanese(p.id,before);store.saveCues(p.id,edited,true);store.saveEnglish(p.id,english)
        cache("project").writeText(snapshot());cache("target").writeText(target.path)
        cache("inode").writeText(inode(target).toString())
        if(case.endsWith("changed") || case.endsWith("valid")){
            val donor=File(store.models,"qa-local-donor");donor.writeBytes(if(case.endsWith("valid")) good() else other())
            cache("donor-inode").writeText(inode(donor).toString())
        }
        if(case.startsWith("enqueue-")) cache("boundary").writeText("after")
        if(case=="before-enqueue") cache("boundary").writeText("before")
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("project listed"){vm.state.value.projects.any{it.id==p.id}}
            click("Open latest project",description=true)
            waitFor("editor"){vm.state.value.active?.id==p.id && vm.state.value.englishStale && !vm.state.value.running}
            action(translation)
            waitFor("on-demand mismatch"){!vm.state.value.running && damage() && vm.state.value.error.orEmpty().contains("integrity check",true)}
            assertEquals(emptyList<String>(),requests());kept();assertTrue("old bytes before consent",target.readBytes().contentEquals(old()));prompt(translation)
            click(if(translation) "Replace model" else "Replace model files")
            if(cache("boundary").isFile) waitFor("witnessed binder boundary"){cache("witness").isFile && cache("witness").readText()==cache("boundary").readText()}
            if(case=="before-enqueue"){ assertTrue(rows().isEmpty());assertTrue(requests().isEmpty());cache("id").writeText("-1") }
            else {
                waitFor("single actual Android row and GET"){rows().size==1 && requests()==listOf(path)}
                val row=rows().single();assertTrue(row.id>0);assertEquals(DownloadManager.STATUS_RUNNING,row.status)
                if(!case.startsWith("enqueue-")) waitFor("attached and persisted"){prefs.getLong(pin.name,-1)==row.id && vm.state.value.stage.startsWith("Downloading ")}
                cache("id").writeText(row.id.toString())
                Log.i("StudioRepairDeathQA","LIVE "+case+" actual="+row.id+" recorded="+prefs.getLong(pin.name,-1)+" uri="+row.local)
            }
            assertEquals(cache("inode").readText().toLong(),inode(target))
            cache("ready").writeText(Process.myPid().toString())
            SystemClock.sleep(100_000);fail("QA host did not force-stop live app")
        }
    }
    /** A distinct, short-lived writer with the package's normal scoped-storage access.
     * It opens no activity, controller or transfer observer; the host stops it before cold Studio.
     * Shell's run-as cannot write this scoped external directory on the tested Android image. */
    @Test fun independentlyRestoreScopedFileWithoutOpeningStudio() {
        fixture();assertTrue(case.endsWith("changed") || case.endsWith("valid"))
        assertNotEquals(cache("ready").readText().toInt(),Process.myPid())
        val row=rows().single()
        assertEquals(cache("id").readText().toLong(),row.id);assertEquals(DownloadManager.STATUS_RUNNING,row.status)
        assertTrue("unchanged target before independent restore",target.readBytes().contentEquals(old()))
        assertEquals(cache("inode").readText().toLong(),inode(target))
        val donor=File(store.models,"qa-local-donor")
        assertTrue(donor.readBytes().contentEquals(if(case.endsWith("valid")) good() else other()))
        val replacement=cache("donor-inode").readText().toLong();assertEquals(replacement,inode(donor))
        assertTrue("atomic scoped replacement",donor.renameTo(target));assertEquals(replacement,inode(target));assertFalse(donor.exists())
        assertEquals(listOf(path),requests());cache("writer-pid").writeText(Process.myPid().toString())
        Log.i("StudioRepairDeathQA","INDEPENDENT_SCOPED_WRITER "+case+" pid="+Process.myPid()+" row="+row.id+" newInode="+replacement)
    }
    @Test fun coldOpenAndCheckRepairAfterRealDeath() {
        fixture();assertNotEquals(cache("ready").readText().toInt(),Process.myPid())
        val rowId=cache("id").readText().toLong()
        // No initial vm access: let Android Downloads become terminal while Studio's worker is still absent.
        if(case=="before-enqueue"){assertTrue(rows().isEmpty());assertTrue(requests().isEmpty())}
        else {
            val awaiting=if(case=="translator-live") DownloadManager.STATUS_RUNNING else if(case.endsWith("http")) DownloadManager.STATUS_FAILED else DownloadManager.STATUS_SUCCESSFUL
            val end=SystemClock.elapsedRealtime()+25_000
            while(rows().singleOrNull()?.let{it.id==rowId && it.status==awaiting}!=true && SystemClock.elapsedRealtime()<end) SystemClock.sleep(50)
            Log.i("StudioRepairDeathQA","COLD "+case+" originalID="+rowId+" rowsBeforeWorker="+rows()+" GETs="+requests())
            assertEquals("expected original real Android row",listOf(rowId),rows().map{it.id})
            assertEquals("OS status before normal app reopened",awaiting,rows().single().status)
            assertEquals(listOf(path),requests())
            if(case=="enqueue-removed") {
                // The operating system demonstrably finished the row. External removal before
                // the ordinary Activity opens is observationally different from "never started".
                assertEquals(1,dm.remove(rowId));assertTrue(rows().isEmpty())
            }
        }
        // A same-URL OS row is not the interrupted choice. Keep its ID and bytes untouched.
        // Only this independently identified control may make its own GET in the pre-enqueue case.
        val neighborFile=File(store.models,"qa-independent-transfer.bin")
        val neighborBody="Unrelated QA download, same URL but a different row and destination".toByteArray()
        val neighbor=if(case=="before-enqueue") {
            val id=dm.enqueue(DownloadManager.Request(Uri.parse(pin.url)).setTitle("Independent QA download")
                .addRequestHeader("X-Studio-QA-Neighbor","independent").setDestinationUri(Uri.fromFile(neighborFile)))
            val until=SystemClock.elapsedRealtime()+20_000
            while(rows().singleOrNull()?.let{it.id==id && it.status==DownloadManager.STATUS_SUCCESSFUL}!=true && SystemClock.elapsedRealtime()<until) SystemClock.sleep(40)
            assertEquals(id,rows().single().id);assertArrayEquals(neighborBody,neighborFile.readBytes())
            assertEquals(listOf(path+"#neighbor"),requests());id
        } else null
        val swapped=case.endsWith("changed") || case.endsWith("valid")
        if(swapped) assertNotEquals("the writer must not be reused as the Studio process",cache("writer-pid").readText().toInt(),Process.myPid())
        val expectedInode=cache(if(swapped) "donor-inode" else "inode").readText().toLong()
        assertEquals(expectedInode,inode(target))
        assertTrue("cold target bytes before launching Studio",target.readBytes().contentEquals(if(case.endsWith("changed")) other() else if(case.endsWith("valid")) good() else old()));kept()
        ActivityScenario.launch(MainActivity::class.java).use {
            if(case=="translator-live"){
                waitFor("same live repair"){vm.state.value.downloading && vm.state.value.stage.startsWith("Downloading ") && prefs.getLong(pin.name,-1)==rowId}
                click("Pipeline");waitFor("normal pipeline shows the live job"){uiNode(root(),vm.state.value.stage)!=null}
                assertEquals(listOf(rowId),rows().map{it.id});assertEquals(listOf(path),requests());http("release")
            }
            waitFor("cold project scan completed"){vm.state.value.projects.any{it.id==project().id}}
            // Detect the real orphan separately from a slow verification or a missing UI element.
            if(!vm.state.value.downloading && case.startsWith("enqueue-"))
                assertTrue("OS row "+rowId+" is orphaned on cold open; recorded="+prefs.all.keys+"; no active watcher",rows().isEmpty())
            waitFor("recovered repair reached a terminal decision"){!vm.state.value.downloading}
            val s=vm.state.value
            val failure=case.endsWith("changed")||case.endsWith("http")||case.endsWith("body")||case=="before-enqueue"||case=="enqueue-removed"
            Log.i("StudioRepairDeathQA","DECISION "+case+" error="+s.error+" info="+s.info+" rows="+rows().size)
            if(failure){
                val expected=when{case.endsWith("changed")->"changed";case.endsWith("http")->"HTTP 404";case.endsWith("body")->"verification";else->"does not list"}
                assertTrue("No actionable terminal decision for "+case+": "+s.error,s.error.orEmpty().contains(expected,true))
                if(case=="enqueue-removed") assertFalse("It definitely started; do not report otherwise",s.error.orEmpty().startsWith("Android did not start"))
                assertTrue("retained mismatch must offer fresh repair",damage());assertEquals(expectedInode,inode(target))
                assertTrue("exact retained target",target.readBytes().contentEquals(if(case.endsWith("changed")) other() else old()))
                click("Open latest project",description=true);waitFor("editor reopened"){vm.state.value.active?.id==project().id && !vm.state.value.running}
                prompt(translation);click("Not now");assertFalse(vm.state.value.downloading)
            } else {
                assertNull(s.error,s.error);assertTrue("verified installed bytes",target.readBytes().contentEquals(good()))
                if(case=="translator-valid") assertEquals("valid local donor wins",expectedInode,inode(target))
                else assertNotEquals("staged replacement installed",expectedInode,inode(target))
                assertTrue(if(translation) s.translationModelCanCheck else s.modelsReady)
            }
            assertEquals("Retire only the selected Android row",listOfNotNull(neighbor),rows().map{it.id})
            if(neighbor!=null) assertArrayEquals(neighborBody,neighborFile.readBytes())
            assertFalse(prefs.contains(pin.name));assertFalse(prefs.contains("stage:"+pin.name));assertFalse(prefs.contains("replace:"+pin.name));assertFalse(prefs.contains("request-source:"+pin.name))
            assertFalse("staging leftovers",store.models.listFiles().orEmpty().any{it.name.endsWith(".part")});kept()
            assertEquals(if(neighbor!=null) listOf(path+"#neighbor") else listOf(path),requests())
            Log.i("StudioRepairDeathQA","PASS "+case+" pid="+cache("ready").readText()+"->"+Process.myPid()+" osRow="+rowId+
                " StudioGETs="+requests().count{it==path}+" unrelatedGETs="+requests().count{it.endsWith("#neighbor")}+"; verified bytes, inode, no duplicate or leftover, project tracks and audio intact.")
        }
    }
}
