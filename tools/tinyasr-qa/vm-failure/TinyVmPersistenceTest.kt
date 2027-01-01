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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

/** Android shell only: real VM, StudioStore, disk, worker, Kotlin engine and JNI. */
@org.junit.FixMethodOrder(org.junit.runners.MethodSorters.NAME_ASCENDING)
class TinyVmPersistenceTest {
    private companion object { @Volatile var qualified = false }
    // Independent instance: no VM, worker, weights or filesystem in this preflight.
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
    @Test fun adapterIsolatedFluentAndServiceCalls() {
        val app=RecordingApp()
        val probe=Intent(app, RecordingApp::class.java)
        assertSame(probe,probe.setAction("first"));assertSame(probe,probe.setAction("second"))
        app.checkNotice(probe,RecordingApp::class.java,"second")
        assertTrue(app.received.isEmpty())
        StudioBackgroundService.show(app,StudioBackgroundKind.MEDIA)
        StudioBackgroundService.show(app,StudioBackgroundKind.DOWNLOAD)
        assertEquals(2,app.received.size);assertNotSame(app.received[0],app.received[1])
        app.checkNotice(app.received[0],StudioBackgroundService::class.java,"MEDIA")
        app.checkNotice(app.received[1],StudioBackgroundService::class.java,"DOWNLOAD")
        qualified=true
        println("INTENT_GATE fluent=same target=StudioBackgroundService calls=2 actions=MEDIA,DOWNLOAD no_service=true")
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
    private fun exercise(mode:String, existing:Boolean) {
        org.junit.Assume.assumeTrue("Notification adapter qualification required",qualified)
        val dir=Files.createTempDirectory("tiny-vm").toFile()
        val app=Host(dir,mode)
        val release=File(app.cacheDir,"release-finish")
        val store=StudioStore(app)
        val p=StudioProject("subject","","Synthetic existing audio",2,StudioMode.AUDIO,"synthetic-audio",1720000000000L)
        val other=StudioProject("other","","Other project",0,StudioMode.AUDIO,"synthetic-other",1720000000100L)
        val preset=StudioPreset.TinyAsrJapanese
        try {
            preset.required.forEach { row ->
                File(store.models,row.name).writeBytes(requireNotNull(javaClass.getResourceAsStream("/tiny-unpack-controls/"+row.name)).use{it.readBytes()})
            }
            store.save(other);store.saveCues(other.id,listOf(Cue(12,160,"Other project.")),true)
            store.save(p);val audio=store.audioFile(p);val originalWav=wav();audio.writeBytes(originalWav)
            if(existing){store.saveCues(p.id,edited,true)
                File(app.filesDir,"studio/projects/subject.raw-ja.srt").writeText(Subtitle.srt(raw,preserveRecognizerSpacing=true))}
            val before=snapshot(app.filesDir)
            val vm=StudioViewModel(app)
            vm.setPreset(preset)
            waitFor(vm,"catalog and saved project"){vm.state.value.modelsReady && vm.state.value.projects.contains(p)}
            vm.openProjectById(p.id);join(vm)
            fun checkSelection(s:StudioState){
                assertEquals(p,s.active);assertEquals(preset,s.preset);assertNull(s.secondPreset);assertTrue(s.hasAudio);assertTrue(s.modelsReady)
            }
            fun original(s:StudioState){
                checkSelection(s);assertEquals(if(existing)edited else emptyList<Cue>(),s.cues)
                assertEquals(existing,s.savedCues);assertEquals(existing,s.hasRawJapanese)
                assertEquals(before,snapshot(app.filesDir))
            }
            original(vm.state.value)
            assertTrue(app.received.isEmpty())
            vm.start() // the same callback invoked by MainActivity.runMediaJob()
            app.checkNotice(app.received.single(),StudioBackgroundService::class.java,"MEDIA")
            println("VM_NOTICE mode="+mode+" prior="+existing+" calls=1 action=MEDIA target=StudioBackgroundService")
            waitFor(vm,"native finish after two callbacks"){File(app.cacheDir,"at-finish").isFile}
            val mid=vm.state.value
            assertTrue(mid.running && mid.backgroundWork);assertTrue(mid.jobStartedMs>0);assertEquals(2,mid.liveTranscript?.total)
            assertEquals(previews,mid.liveTranscript?.recent);assertEquals("Finishing TinyASR timed words",mid.stage)
            original(mid)
            release.writeText("finish");join(vm)
            val end=vm.state.value
            assertFalse(end.running);assertFalse(end.backgroundWork);checkSelection(end);assertNull(end.liveTranscript)
            val trace=end.jobTrace.map{it.label}
            assertArrayEquals(originalWav,audio.readBytes())
            assertTrue(File(app.cacheDir,"studio-tinyasr").listFiles()!!.isEmpty())
            val reopened=StudioStore(app)
            assertEquals(p,reopened.projects().single{it.id==p.id});assertEquals(listOf(Cue(12,160,"Other project.")),reopened.loadCues(other.id))
            val done=previews+Cue(1222,2002,"終わり。")
            if(mode=="ok"){
                assertNull(end.error);assertEquals("3 subtitles ready.",end.info)
                assertTrue("TinyASR Japanese ready" in trace && "Saving subtitles" in trace)
                assertEquals(done,reopened.loadCues(p.id));assertEquals(done,end.cues);assertTrue(end.savedCues && end.hasRawJapanese)
                assertEquals(Subtitle.srt(done,preserveRecognizerSpacing=true),requireNotNull(reopened.rawJapaneseSrt(p.id)).readText())
            }else{
                assertEquals("TinyASR returned overlapping or out-of-order words.",end.error);assertNull(end.info)
                assertTrue(trace.last().startsWith("Stopped:"));assertFalse("Saving subtitles" in trace);assertFalse("TinyASR Japanese ready" in trace)
                original(end);assertEquals(if(existing)edited else emptyList<Cue>(),reopened.loadCues(p.id))
                assertEquals(existing,reopened.hasCues(p.id))
                assertEquals(if(existing)Subtitle.srt(raw,preserveRecognizerSpacing=true) else null,reopened.rawJapaneseSrt(p.id)?.readText())
            }
            // Fresh VM with separately re-discovered project list, not the first VM's state.
            val again=StudioViewModel(app)
            waitFor(again,"fresh catalog"){again.state.value.projects.contains(p)&&again.state.value.modelsReady}
            again.openProjectById(p.id);join(again)
            checkSelection(again.state.value)
            if(mode=="ok"){assertEquals(done,again.state.value.cues);assertTrue(again.state.value.savedCues && again.state.value.hasRawJapanese)}
            else original(again.state.value)
            println("VM_GATE mode="+mode+" prior="+existing+" live=2 refreshed=true stored="+again.state.value.cues.size+" saved="+again.state.value.savedCues)
        }finally{release.writeText("finish");dir.deleteRecursively()}
    }
    @Test fun lateFailureKeepsDistinctEditedAndRawTracks()=exercise("overlap",true)
    @Test fun lateFailureCreatesNoTracksOnEmptyProject()=exercise("overlap",false)
    @Test fun goodFinishReplacesTracksAndReopens()=exercise("ok",true)
}
