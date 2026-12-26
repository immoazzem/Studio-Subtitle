package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.SystemClock
import android.system.Os
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Normal Studio editor and real Android DownloadManager. All three pins in this disposable
 * build are synthetic; the HTTP response is held so the OS row and any local changes are observed
 * strictly between consent and finalization. No native engine or model weights are needed. */
@RunWith(AndroidJUnit4::class)
class TerminalModelRepairJourneyTest : ArchiveQaFixture() {
    private val dm get() = app.getSystemService(DownloadManager::class.java)
    private val prefs get() = app.getSharedPreferences("studio_model_downloads_v1",Context.MODE_PRIVATE)
    private enum class End { HTTP, REMOVED, STOP, BAD_BODY, VALID_SWAP, INVALID_SWAP, MISSING_THEN_BAD, NATURAL_HTTP, DIALOG_SWAP, DIALOG_SAME_BAD }
    private class Gate : Closeable {
        val paths = CopyOnWriteArrayList<String>()
        private val responses = LinkedBlockingQueue<Pair<Int,ByteArray>>()
        private val socket = ServerSocket().apply {
            reuseAddress=true; bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"),37371))
        }
        @Volatile private var peer:Socket?=null
        private val worker = thread(isDaemon=true) {
            while (!socket.isClosed) try {
                socket.accept().use { s ->
                    peer=s; s.soTimeout=5000
                    val reader=s.getInputStream().bufferedReader(Charsets.US_ASCII)
                    val line=reader.readLine() ?: return@use
                    val path=line.split(' ').getOrNull(1) ?: return@use
                    while (!reader.readLine().isNullOrEmpty()) { }
                    paths.add(path)
                    val (code,data)=responses.poll(60,TimeUnit.SECONDS) ?: return@use
                    val status=if(code==200) "200 OK" else "404 Not Found"
                    val header="HTTP/1.1 "+status+"\r\nContent-Type: application/octet-stream\r\nConnection: close\r\nContent-Length: "+data.size+"\r\n\r\n"
                    s.getOutputStream().apply { write(header.toByteArray(Charsets.US_ASCII)); write(data); flush() }
                }
            } catch (_: java.io.IOException) { /* A user/OS-removed transfer can close its socket. */ }
              catch (_: InterruptedException) { break }
        }
        fun reply(code:Int,bytes:ByteArray=byteArrayOf()) { responses.add(code to bytes) }
        override fun close() { socket.close();peer?.close();worker.interrupt();worker.join(2000) }
    }
    private fun waitFor(label:String, f:()->Boolean) {
        val limit=SystemClock.elapsedRealtime()+25_000
        while(!f()) {
            if(SystemClock.elapsedRealtime()>=limit) throw AssertionError("Timed out: "+label+"; stage="+vm.state.value.stage+"; error="+vm.state.value.error)
            SystemClock.sleep(35)
        }
    }
    // No Compose test frame clock: the production Choreographer/main Looper owns all sheet and
    // dialog construction even while the real IO worker is publishing state. One actual screen
    // click per user action; read only this isolated Studio package's visible accessibility tree.
    private fun uiNode(n:AccessibilityNodeInfo?, label:String, description:Boolean=false):AccessibilityNodeInfo? {
        if(n==null) return null
        if(n.isVisibleToUser && (n.contentDescription?.toString()==label || !description && n.text?.toString()==label)) return n
        for(i in 0 until n.childCount) uiNode(n.getChild(i),label,description)?.let{return it}
        return null
    }
    private fun root() = inst.uiAutomation.rootInActiveWindow?.takeIf { it.packageName?.toString()==app.packageName }
    private fun expose(n:AccessibilityNodeInfo?, action:Int):Boolean {
        if(n==null || !n.isVisibleToUser)return false
        for(i in 0 until n.childCount) if(expose(n.getChild(i),action))return true
        return n.isEnabled && n.actionList.any{it.id==action} && n.performAction(action)
    }
    private fun click(label:String, description:Boolean=false) {
        var allowScrollAt=SystemClock.elapsedRealtime()+1_000
        waitFor("enabled Android screen action: "+label) {
            val window=root()
            var node=uiNode(window,label,description)
            while(node!=null) {
                if(node.isEnabled && node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@waitFor true
                node=node.parent
            }
            if(!description && SystemClock.elapsedRealtime()>=allowScrollAt) {
                if(!expose(window,AccessibilityNodeInfo.ACTION_EXPAND)) expose(window,AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                allowScrollAt=SystemClock.elapsedRealtime()+600
            }
            false
        }
    }
    private fun tools() = click("Project tools",description=true)
    private fun action(t:Boolean) {
        tools()
        if(t) click("Translate to English") else { click("Transcribe again"); click("Run again") }
    }
    private fun prompt(t:Boolean,missing:Boolean=false) {
        tools()
        if(t) click("Translate to English") else click("Repair selected models")
        val title=if(t) {
            if(missing) "Download the offline translator?" else "Replace the offline translator?"
        } else "Replace damaged speech models?"
        waitFor("visible Android dialog: "+title) { uiNode(root(),title)!=null }
    }
    private fun row(id:Long) = dm.query(DownloadManager.Query().setFilterById(id)).use { it.moveToFirst() }
    private fun runCase(t:Boolean,end:End) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("modelFixture")=="terminal")
        val speech=StudioModels.speech; val vad=StudioModels.vad; val translator=StudioTranslationModel.file
        val pins=listOf(speech,vad,translator)
        assertEquals(listOf("speech","vad","translator").map{"http://127.0.0.1:37371/"+it},pins.map{it.url})
        assertTrue(pins.all{it.bytes in 100_000L..4_194_304L})
        val pin=if(t) translator else speech; val path=if(t) "/translator" else "/speech"
        val file=File(store.models,pin.name)
        val good=ByteArray(pin.bytes.toInt()){if(t) 84 else 83}
        val old=(if(end==End.DIALOG_SWAP) good.copyOf(1201) else good.clone()).also{it[it.lastIndex]=1}
        val different=(if(end==End.DIALOG_SWAP) good.copyOf(1331) else good.clone()).also{it[0]=2}
        val missing=end==End.MISSING_THEN_BAD
        val vadBytes=ByteArray(vad.bytes.toInt()){86}
        File(store.models,vad.name).writeBytes(vadBytes)
        if(t) File(store.models,speech.name).writeBytes(ByteArray(speech.bytes.toInt()){83})
        if(!missing) file.writeBytes(old)
        val n=16_000
        val audio=ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
        val source=File(app.cacheDir,"Terminal repair.wav").apply{writeBytes(audio)}
        val p=StudioProject("terminal-repair",Uri.fromFile(source).toString(),source.name,0,StudioMode.AUDIO,"terminal-fixture",1)
        store.save(p); store.audioFile(p).writeBytes(audio)
        store.saveRawJapanese(p.id,before);store.saveCues(p.id,edited,true);store.saveEnglish(p.id,english)
        val base=File(app.filesDir,"studio/projects")
        val tracks=StudioMediaResultFiles(base).current(p.id)
        val originals=listOf(tracks.raw,tracks.edited,File(base,p.id+".en.cues")).associateWith{it.readBytes()}
        fun kept() {
            originals.forEach { (f,bytes)->assertArrayEquals("saved project bytes "+f.extension,bytes,f.readBytes()) }
            assertEquals(edited,store.loadCues(p.id));assertEquals(english,store.loadEnglish(p.id))
            assertArrayEquals(audio,store.audioFile(p).readBytes());assertArrayEquals(audio,source.readBytes())
            assertArrayEquals(vadBytes,File(store.models,vad.name).readBytes())
        }
        fun damage()=if(t) vm.state.value.translationModelDamaged else pin.name in vm.state.value.damagedSpeechModels
        fun local()=if(t) StudioInstalledTranslation.state(file).name else StudioSpeechFiles.state(store.models,pin).name
        fun confirm()=click(if(t) { if(missing) "Download model" else "Replace model" } else "Replace model files")
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
        Gate().use { server -> ActivityScenario.launch(MainActivity::class.java).use {
            waitFor("project listed"){vm.state.value.projects.any{it.id==p.id}}
            click("Open latest project",description=true)
            waitFor("normal editor with saved tracks"){vm.state.value.active?.id==p.id && !vm.state.value.running && vm.state.value.englishStale}
            if(!missing && end!=End.DIALOG_SWAP) {
                action(t)
                waitFor("first on-demand pin check"){!vm.state.value.running && vm.state.value.error.orEmpty().contains("integrity check",true) && damage()}
            }
            kept(); assertEquals(emptyList<String>(),server.paths.toList())
            prompt(t,missing)
            if(end==End.DIALOG_SWAP || end==End.DIALOG_SAME_BAD) {
                // Switch either two truncated copies or two distinct full-length but wrong copies
                // after the dialog is visible, before the real confirmation click.
                val donor=File.createTempFile("new-dialog-file-",".model",store.models)
                donor.writeBytes(different); val inode=Os.lstat(donor.path).st_ino;assertTrue(donor.renameTo(file))
                server.reply(200,good) // a stale approval must not even start this GET
                confirm()
                waitFor("stale review refused or stale request observed") {
                    !vm.state.value.downloading && (vm.state.value.error!=null || server.paths.isNotEmpty())
                }
                Log.i("StudioRepairQA","DIALOG "+end+" "+path+" GETs="+server.paths.size+" kept="+file.readBytes().contentEquals(different)+" error="+vm.state.value.error)
                assertTrue("Must require review of the changed file, not replace it: "+vm.state.value.error,vm.state.value.error.orEmpty().contains("changed",true))
                assertEquals(emptyList<String>(),server.paths.toList());assertEquals(inode,Os.lstat(file.path).st_ino)
                assertArrayEquals(different,file.readBytes());kept();assertTrue(damage())
                prompt(t);click("Not now")
                Log.i("StudioRepairQA","PASS "+end+" "+path+" GETs=0; changed local copy kept and fresh repair prompt verified.")
                return
            }
            confirm()
            waitFor("actual GET, tracked OS ID and attached observer"){server.paths.toList()==listOf(path) && prefs.getLong(pin.name,-1)>=0 && vm.state.value.stage.startsWith("Downloading ")}
            val id=prefs.getLong(pin.name,-1);assertTrue(row(id))
            val natural=local()
            val origInode=if(file.exists()) Os.lstat(file.path).st_ino else -1
            var replacedInode=-1L
            when(end) {
                End.VALID_SWAP,End.INVALID_SWAP,End.MISSING_THEN_BAD -> {
                    val donor=File.createTempFile("other-local-",".model",store.models)
                    donor.writeBytes(if(end==End.VALID_SWAP) good else different); replacedInode=Os.lstat(donor.path).st_ino
                    assertTrue(donor.renameTo(file)); assertNotEquals(origInode,replacedInode)
                }
                End.NATURAL_HTTP -> Unit
                else -> {
                    // Guarantee deterministic receipt expiry even if this Android build or ordering
                    // did not re-stamp the retained file. No byte or permission changes.
                    assertTrue(file.setLastModified(file.lastModified()-5000L))
                    assertArrayEquals(old,file.readBytes());assertEquals(origInode,Os.lstat(file.path).st_ino)
                    assertEquals(if(t) "UNCHECKED" else "CANDIDATE",local())
                }
            }
            Log.i("StudioRepairQA","GATE "+end+" "+path+" provider-only state before controlled change="+natural+" at terminal="+local())
            when(end) {
                End.HTTP,End.NATURAL_HTTP -> server.reply(404)
                End.REMOVED -> assertEquals(1,dm.remove(id))
                End.STOP -> { click("Stop downloads");click("Discard unfinished") }
                End.BAD_BODY -> server.reply(200,different)
                else -> server.reply(200,good)
            }
            waitFor("observer completed") { !vm.state.value.downloading }
            assertFalse("OS row remains",row(id));assertFalse("local transfer record remains",prefs.contains(pin.name))
            assertFalse("staging remains",store.models.listFiles().orEmpty().any{it.name.endsWith(".part")})
            kept();assertEquals(listOf(path),server.paths.toList())
            val result=vm.state.value
            Log.i("StudioRepairQA","OUTCOME "+end+" "+path+" current="+local()+" explicitRepair="+damage()+" error="+result.error+" info="+result.info)
            when(end) {
                End.VALID_SWAP -> {
                    assertNull(result.error,result.error);assertArrayEquals(good,file.readBytes())
                    assertEquals("A verified local replacement must win, not be overwritten even with valid downloaded bytes",replacedInode,Os.lstat(file.path).st_ino)
                    assertFalse(damage())
                }
                else -> {
                    when(end) {
                        End.HTTP,End.NATURAL_HTTP -> assertTrue(result.error,result.error.orEmpty().contains("HTTP 404"))
                        End.REMOVED -> assertTrue(result.error,result.error.orEmpty().contains("removed",true))
                        End.STOP -> assertTrue(result.info,result.info.orEmpty().contains("stopped",true))
                        End.BAD_BODY -> assertTrue(result.error,result.error.orEmpty().contains("verification"))
                        else -> assertTrue("Changed destination must be reported instead of running with stale consent: "+result.error,result.error.orEmpty().contains("changed",true))
                    }
                    val swapped=end==End.INVALID_SWAP || end==End.MISSING_THEN_BAD
                    assertArrayEquals(if(swapped) different else old,file.readBytes())
                    assertEquals(if(swapped) replacedInode else origInode,Os.lstat(file.path).st_ino)
                    assertTrue("Retained wrong bytes must immediately offer repair without another Transcribe/Translate; local="+local(),damage())
                    prompt(t); click("Not now"); assertFalse(vm.state.value.downloading);assertEquals(listOf(path),server.paths.toList())
                    if(end==End.HTTP) {
                        // Retry is explicit; only this one damaged file may be fetched.
                        prompt(t);confirm()
                        waitFor("one fresh GET"){server.paths.toList()==listOf(path,path)}
                        server.reply(200,good)
                        waitFor("explicit retry completed"){!vm.state.value.downloading}
                        assertNull(vm.state.value.error,vm.state.value.error);assertArrayEquals(good,file.readBytes());kept()
                        assertTrue(if(t) vm.state.value.translationModelCanCheck else vm.state.value.modelsReady)
                        assertEquals(listOf(path,path),server.paths.toList())
                    }
                }
            }
            Log.i("StudioRepairQA","PASS "+end+" "+path+" GETs="+server.paths.size+"; retained model/authorization, raw/edit/English/audio and row cleanup verified.")
        } }
    }
    @Test fun changedSameLengthSpeechWhileDialogOpenStillGetsAnActionableDecision() = runCase(false,End.DIALOG_SAME_BAD)
    @Test fun changedSameLengthTranslatorWhileDialogOpenStillGetsAnActionableDecision() = runCase(true,End.DIALOG_SAME_BAD)
    @Test fun newTruncatedTranslatorWhileDialogOpenIsNotAuthorized() = runCase(true,End.DIALOG_SWAP)
    @Test fun newTruncatedSpeechWhileDialogOpenIsNotAuthorized() = runCase(false,End.DIALOG_SWAP)
    @Test fun speech404KeepsExplicitRepairAndAllowsConfirmedRetry() = runCase(false,End.HTTP)
    @Test fun externallyRemovedSpeechRowKeepsExplicitRepair() = runCase(false,End.REMOVED)
    @Test fun stoppedSpeechRepairKeepsExplicitRepair() = runCase(false,End.STOP)
    @Test fun naturalSpeech404ReportsProviderStateWithoutTestRetouch() = runCase(false,End.NATURAL_HTTP)
    @Test fun translator404KeepsExplicitRepair() = runCase(true,End.HTTP)
    @Test fun translatorRejectsBadStagingAndKeepsExplicitRepair() = runCase(true,End.BAD_BODY)
    @Test fun restoredValidTranslatorWinsOverSuccessfulDownload() = runCase(true,End.VALID_SWAP)
    @Test fun changedDamagedTranslatorRequiresFreshConsent() = runCase(true,End.INVALID_SWAP)
    @Test fun appearingTranslatorDuringFirstDownloadRequiresConsent() = runCase(true,End.MISSING_THEN_BAD)
    @Test fun changedDamagedSpeechStillRequiresFreshConsent() = runCase(false,End.INVALID_SWAP)
}
