package com.studiosubtitle

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** Android shell only: real VM, StudioStore, disk, worker, Kotlin engine and JNI. */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AtomicPairTest {
    @org.junit.Before fun hostMain() = Dispatchers.setMain(Dispatchers.Default)
    @org.junit.After fun releaseMain() = Dispatchers.resetMain()
    private open class RecordingApp : Application() {
        val received = mutableListOf<Intent>()
        override fun startForegroundService(service: Intent): ComponentName? {
            received.add(service)
            return null // No Android service is started.
        }
        fun checkNotice(i: Intent, target: Class<*>, action: String) {
            assertEquals(action, i.action)
            assertSame(this, i.javaClass.getMethod("qaOrigin").invoke(i))
            assertSame(target, i.javaClass.getMethod("qaTarget").invoke(i))
        }
    }
    private class Host(val base: File, val mode: String): RecordingApp() {
        val prefs=ConcurrentHashMap<String,SharedPreferences>()
        override fun getApplicationContext(): Context = this
        override fun getFilesDir() = File(base,"files").apply { mkdirs() }
        override fun getCacheDir() = File(base,mode+"-確認𠮷").apply { mkdirs() }
        override fun getExternalFilesDir(type:String?) = File(base,"external").apply { mkdirs() }
        override fun getSharedPreferences(name:String, mode:Int): SharedPreferences = prefs.computeIfAbsent(name) {
            val map=ConcurrentHashMap<String,Any>()
            val c=SharedPreferences::class.java
            Proxy.newProxyInstance(c.classLoader,arrayOf(c)) { _, m, args ->
                when(m.name){
                    "getString","getBoolean","getInt","getLong","getFloat" -> map[args[0] as String] ?: args[1]
                    "contains" -> map.containsKey(args[0] as String)
                    "edit" -> {
                        val e=SharedPreferences.Editor::class.java
                        val values=mutableMapOf<String,Any?>()
                        Proxy.newProxyInstance(e.classLoader,arrayOf(e)) { proxy, method, a ->
                            when(method.name) {
                                "putString","putBoolean","putInt","putLong","putFloat" -> {values[a[0] as String]=a[1];proxy}
                                "remove" -> {values[a[0] as String]=null;proxy}
                                "commit","apply" -> {values.forEach { (k,v)-> if(v==null)map.remove(k)else map[k]=v }; if(method.name=="commit") true else null}
                                else -> error("Unhandled preference edit "+method.name)
                            }
                        }
                    }
                    else -> error("Unhandled preference read "+m.name)
                }
            } as SharedPreferences
        }
    }
    private fun waitFor(vm:StudioViewModel, label:String, ok:()->Boolean) {
        val end=System.nanoTime()+20_000_000_000L
        while(!ok()) {
            check(System.nanoTime()<end){"Wait for "+label+"; running="+vm.state.value.running+" stage="+vm.state.value.stage+" error="+vm.state.value.error}
            Thread.sleep(10)
        }
    }
    // running=false precedes the worker's final refresh. Join for observation only.
    private fun join(vm:StudioViewModel) {
        val f=StudioViewModel::class.java.getDeclaredField("work").apply{isAccessible=true}
        val job=f.get(vm) as Job
        runBlocking { withTimeout(20_000) { job.join() } }
    }
    private val edited=listOf(Cue(10,130,"以前の編集。"),Cue(1110,1650,"古い行。"))
    private val raw=listOf(Cue(101,414,"元の認識。"))
    private val previews=listOf(Cue(120,730,"朝です。"),Cue(880,1120,"𠮷 <&>"))
    private fun wav():ByteArray {
        val n=32017; val b=ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(s:String){b.put(s.toByteArray(Charsets.US_ASCII))}
        tag("RIFF");b.putInt(36+2*n);tag("WAVE");tag("fmt ");b.putInt(16);b.putShort(1);b.putShort(1)
        b.putInt(16000);b.putInt(32000);b.putShort(2);b.putShort(16);tag("data");b.putInt(2*n)
        repeat(n){b.putShort((if(it%2==0)8192 else -16384).toShort())};return b.array()
    }
    private fun snapshot(dir:File) = dir.walkTopDown().filter { it.isFile }.associate {
        it.relativeTo(dir).path to (Files.readAttributes(it.toPath(),BasicFileAttributes::class.java).fileKey().toString() to it.readBytes().toList())
    }
    private val root get() = File(requireNotNull(System.getenv("TRACK_GATE_ROOT")))
    private val done get() = previews+Cue(1222,2002,"終わり。")
    private val p get() = StudioProject("subject","","Synthetic existing audio",2,StudioMode.AUDIO,"synthetic-audio",1720000000000L)
    private val other get() = StudioProject("other","","Other project",0,StudioMode.AUDIO,"synthetic-other",1720000000100L)
    private val otherCues get() = listOf(Cue(12,160,"Other project."))
    private fun open(app:Host):StudioViewModel {
        val vm=StudioViewModel(app)
        vm.setPreset(StudioPreset.TinyAsrJapanese)
        waitFor(vm,"catalog"){vm.state.value.modelsReady && vm.state.value.projects.contains(p)}
        vm.openProjectById(p.id);join(vm)
        assertEquals(p,vm.state.value.active)
        return vm
    }
    private val phase get()=File(root,"phase").readText()
    private fun disk(app:Host)=File(app.filesDir,"studio/projects")
    private fun seedLegacy(app:Host, store:StudioStore) {
        // Literal pre-change format; do not let candidate writer manufacture the legacy fixture.
        val rows="""[{"start":10,"end":130,"text":"以前の編集。"},{"start":1110,"end":1650,"text":"古い行。"}]"""
        File(disk(app),"subject.cues").writeText(rows)
        File(disk(app),"subject.raw-ja.srt").writeText(Subtitle.srt(raw,preserveRecognizerSpacing=true))
        store.saveEnglish(p.id,StudioEnglishTrack(studioCueFingerprint(edited),"neutral-model",0,
            edited.mapIndexed{i,c->c.copy(text="English "+i)}))
    }
    private fun seed(app:Host,store:StudioStore) {
        StudioPreset.TinyAsrJapanese.required.forEach { row ->
            File(store.models,row.name).writeBytes(requireNotNull(javaClass.getResourceAsStream("/tiny-unpack-controls/"+row.name)).use{it.readBytes()})
        }
        store.save(other);store.saveCues(other.id,otherCues,true)
        store.save(p);store.audioFile(p).writeBytes(wav()); seedLegacy(app,store)
        // A second real save must start from an already selected generation, not merely from legacy.
        if(phase=="after" || phase=="beforeSelected") store.saveRecognitionTracks(p.id,edited,raw) {}
        val vm=open(app)
        assertEquals(edited,vm.state.value.cues);assertFalse(vm.state.value.englishStale)
        assertNotNull(vm.state.value.englishTrack)
        assertEquals(Subtitle.srt(raw,preserveRecognizerSpacing=true),store.rawJapaneseSrt(p.id)!!.readText())
        check(app.filesDir.copyRecursively(File(root,"initial")))
    }
    @Test fun writer() {
        val app=Host(root,"ok");val store=StudioStore(app)
        seed(app,store);val vm=open(app)
        check(File(root,"armed").createNewFile())
        vm.start();app.checkNotice(app.received.single(),StudioBackgroundService::class.java,"MEDIA")
        waitFor(vm,"native finish"){File(app.cacheDir,"at-finish").isFile}
        assertEquals(previews,vm.state.value.liveTranscript?.recent)
        File(app.cacheDir,"release-finish").writeText("finish")
        Thread.sleep(120_000)
        fail("No external kill at real selector rename")
    }
    @Test fun coldReader() {
        val killed=File(root,"killed").readText().trim().toLong()
        val me=File("/proc/self/stat").readText().substringBefore(" ").toLong()
        assertNotEquals(killed,me)
        val app=Host(root,"ok");val store=StudioStore(app);val vm=open(app)
        val expected=if(phase=="after")done else edited
        val expectedRaw=if(phase=="after")done else raw
        val s=vm.state.value
        assertEquals(expected,s.cues);assertTrue(s.savedCues && s.hasRawJapanese)
        assertFalse(s.running);assertNull(s.error);assertEquals(phase=="after",s.englishStale)
        assertEquals(expected,store.loadCues(p.id))
        val rawBytes=Subtitle.srt(expectedRaw,preserveRecognizerSpacing=true).toByteArray()
        assertArrayEquals(rawBytes,store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()})
        assertEquals(expectedRaw,StudioSrtImport.parse(rawBytes))
        assertArrayEquals(wav(),store.audioFile(p).readBytes());assertEquals(otherCues,store.loadCues(other.id))
        val initial=File(root,"initial")
        initial.walkTopDown().filter{it.isFile}.forEach{old->
            val rel=old.relativeTo(initial)
            if(rel.path!="studio/projects/subject.ja-head")
                assertArrayEquals(rel.path,old.readBytes(),File(app.filesDir,rel.path).readBytes())
        }
        println("COLD phase="+phase+" writer="+killed+" reader="+me+" edited="+s.cues.size+" raw="+expectedRaw.size+" englishStale="+s.englishStale+" preserved=wav,legacy,english,metadata,other")
    }
    @Test fun ordinarySuccessAndStoreContracts() {
        val app=Host(root,"ok");val store=StudioStore(app)
        seed(app,store);val vm=open(app);vm.start()
        waitFor(vm,"native finish"){File(app.cacheDir,"at-finish").isFile}
        File(app.cacheDir,"release-finish").writeText("finish")
        join(vm)
        assertNull(vm.state.value.error);assertEquals("3 subtitles ready.",vm.state.value.info)
        assertEquals(done,vm.state.value.cues);assertTrue(vm.state.value.hasRawJapanese && vm.state.value.englishStale)
        val rawBytes=Subtitle.srt(done,preserveRecognizerSpacing=true).toByteArray()
        assertArrayEquals(rawBytes,store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()})
        val editedAgain=done.mapIndexed{i,c->if(i==0)c.copy(text="Edited after recognition.") else c}
        vm.updateCues(editedAgain)
        waitFor(vm,"editor autosave"){StudioStore(app).loadCues(p.id)==editedAgain}
        val again=open(app)
        assertEquals(editedAgain,again.state.value.cues);assertTrue(again.state.value.englishStale)
        assertEquals(editedAgain,StudioSrtImport.parse(Subtitle.srt(again.state.value.cues).toByteArray()))
        assertArrayEquals(rawBytes,store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()})
        // Cancel at the very last checkpoint with the new head fully staged.
        try {
            store.saveRecognitionTracks(p.id,emptyList(),emptyList()) {
                if(File(disk(app),"subject.ja-head.pending").isFile) throw kotlinx.coroutines.CancellationException("test stop")
            }
            fail("cancel not observed")
        } catch(_:kotlinx.coroutines.CancellationException) {}
        assertEquals(editedAgain,StudioStore(app).loadCues(p.id))
        assertArrayEquals(rawBytes,store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()})
        // A filesystem preparation error also must not publish the staged new pair.
        val blocked=File(disk(app),"subject.ja-head.pending");check(blocked.mkdir())
        try {
            assertThrows(java.io.IOException::class.java){store.saveRecognitionTracks(p.id,emptyList(),emptyList()){}}
            assertEquals(editedAgain,StudioStore(app).loadCues(p.id))
            assertArrayEquals(rawBytes,store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()})
        } finally { check(blocked.delete()) }
        // Keep the already-open export stable when the same slot is later reused.
        store.openRawJapaneseSrt(p.id)!!.use { inFlight ->
            store.saveRecognitionTracks(p.id,emptyList(),emptyList()){}
            val empty=open(app).state.value
            assertTrue(empty.savedCues);assertFalse(empty.hasRawJapanese);assertTrue(empty.cues.isEmpty())
            assertNull(store.rawJapaneseSrt(p.id));assertNull(store.openRawJapaneseSrt(p.id))
            store.saveRecognitionTracks(p.id,emptyList(),raw){}
            assertArrayEquals(rawBytes,inFlight.readBytes())
        }
        val rawOnly=open(app).state.value
        assertTrue(rawOnly.savedCues && rawOnly.cues.isEmpty() && rawOnly.hasRawJapanese)
        assertEquals(raw,store.openRawJapaneseSrt(p.id)!!.use{StudioSrtImport.parse(it)})
        val rows=disk(app).listFiles()!!.map{it.name}
        assertEquals(4,rows.count{it.startsWith("subject.ja-a.") || it.startsWith("subject.ja-b.")})
        assertTrue(rows.none{it.endsWith(".pending")})
        // Import-only projects are still read/updated in place and never gain a raw track.
        val imported=StudioProject("imported","","Subtitles",-1,StudioMode.SUBTITLE_ONLY,"srt:fixture",1)
        store.storeSubtitleImport(imported,edited);store.saveCues(imported.id,otherCues,true)
        store.storeSubtitleImport(imported,edited)
        assertEquals(otherCues,store.loadCues(imported.id));assertNull(store.rawJapaneseSrt(imported.id))
        assertEquals(otherCues,store.loadCues(other.id));assertArrayEquals(wav(),store.audioFile(p).readBytes())
        // A damaged selected pair must not fall through to a plausible but obsolete legacy pair.
        val active=File(disk(app),"subject.ja-head").readText()
        check(File(disk(app),"subject.ja-"+active+".raw-ja.srt").delete())
        assertThrows(java.io.IOException::class.java){StudioStore(app).loadCues(p.id)}
        File(disk(app),"subject.ja-head").writeText("../other")
        assertThrows(java.io.IOException::class.java){StudioStore(app).rawJapaneseSrt(p.id)}
        println("CONTROL normal=3 edited=independent raw=unchanged export=old-open-fd cancel=precommit empty=absent rawOnly=present legacy=import-retained corruption=fail-closed slots=2")
    }
}
