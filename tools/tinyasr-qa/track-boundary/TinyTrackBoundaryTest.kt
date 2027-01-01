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
class TinyTrackBoundaryTest {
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
    @Test fun writer() {
        val app=Host(root,"ok")
        val store=StudioStore(app)
        StudioPreset.TinyAsrJapanese.required.forEach { row ->
            File(store.models,row.name).writeBytes(requireNotNull(javaClass.getResourceAsStream("/tiny-unpack-controls/"+row.name)).use{it.readBytes()})
        }
        store.save(other);store.saveCues(other.id,otherCues,true)
        store.save(p);store.audioFile(p).writeBytes(wav())
        store.saveCues(p.id,edited,true);store.saveRawJapanese(p.id,raw)
        val vm=open(app)
        assertEquals(edited,vm.state.value.cues)
        assertEquals(Subtitle.srt(raw,preserveRecognizerSpacing=true),store.rawJapaneseSrt(p.id)!!.readText())
        // Keep the initial real files OUTSIDE the app's filesDir for independent byte comparison.
        check(app.filesDir.copyRecursively(File(root,"initial")))
        File(root,"armed").createNewFile().also{check(it)}
        vm.start()
        app.checkNotice(app.received.single(),StudioBackgroundService::class.java,"MEDIA")
        waitFor(vm,"native finish"){File(app.cacheDir,"at-finish").isFile}
        assertEquals(previews,vm.state.value.liveTranscript?.recent)
        File(app.cacheDir,"release-finish").writeText("finish")
        // The supervisor MUST kill this test worker. A normal exit, exception or timeout cannot pass.
        Thread.sleep(120_000)
        fail("Inter-write kill was not observed")
    }
    @Test fun coldReader() {
        val writer=File(root,"killed").readText().trim().toLong()
        val reader=File("/proc/self/stat").readText().substringBefore(" ").toLong()
        assertNotEquals(writer,reader)
        val app=Host(root,"ok"); val store=StudioStore(app)
        val initial=File(root,"initial")
        val changed=snapshot(app.filesDir).mapValues{it.value.second}
        val prior=snapshot(initial).mapValues{it.value.second}
        assertEquals(prior.keys,changed.keys)
        assertEquals(setOf("studio/projects/subject.cues"),changed.keys.filter{changed[it]!=prior[it]}.toSet())
        val vm=open(app)
        val s=vm.state.value
        assertFalse(s.running);assertNull(s.error)
        assertTrue(s.savedCues && s.hasRawJapanese)
        assertEquals(done,s.cues);assertEquals(done,store.loadCues(p.id))
        val actualRaw=store.rawJapaneseSrt(p.id)!!.readText()
        assertEquals(Subtitle.srt(raw,preserveRecognizerSpacing=true),actualRaw)
        assertNotEquals(Subtitle.srt(done,preserveRecognizerSpacing=true),actualRaw)
        assertEquals(otherCues,store.loadCues(other.id));assertArrayEquals(wav(),store.audioFile(p).readBytes())
        assertEquals(changed,snapshot(app.filesDir).mapValues{it.value.second})
        println("COLD_MIX writer="+writer+" reader="+reader+" edited=new:3 raw=old:1 saved=true error=none unchanged=wav,other,raw,metadata")
    }
}
