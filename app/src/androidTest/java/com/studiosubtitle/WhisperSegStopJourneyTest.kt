package com.studiosubtitle

import android.app.Instrumentation
import android.content.ContentUris
import android.content.Intent
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.view.accessibility.AccessibilityNodeInfo
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.system.Os
import android.util.Log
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

/** Real CPU OrtSession.run through the ordinary Chronos project worker. The staged graph is
 * a bounded synthetic workload, not evidence about a trained model or transcription quality. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class WhisperSegStopJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val disk get() = StudioStore(app)
    private val qa get() = File(app.cacheDir, "whisperseg-stop-qa")
    private fun witness(name:String) = File(qa,name).takeIf { it.isFile }?.readText()
    private fun hash(f:File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
    private fun waitFor(label:String, ms:Long=40_000, test:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+ms
        while(!test()) {
            if(SystemClock.elapsedRealtime()>=end) throw AssertionError("Waiting for "+label+
                "; state="+vm.state.value.jobControl+"; stage="+vm.state.value.stage+"; error="+vm.state.value.error+
                "; exit1="+witness("exit-1")+"; exit2="+witness("exit-2"))
            SystemClock.sleep(20)
        }
    }
    private fun tap(label:String) = ui.onNodeWithText(label).performClick()
    private fun rerun() {
        ui.onNodeWithContentDescription("Project tools").performClick()
        tap("Transcribe again"); tap("Run again")
    }
    private fun activeNativeRun(n:Int):Boolean {
        val tid=witness("entered-"+n)?.toLongOrNull() ?: return false
        if(witness("exit-"+n)!=null) return false
        return Thread.getAllStackTraces().any { (thread, trace) ->
            thread.id==tid && trace.any { it.className=="ai.onnxruntime.OrtSession" && it.methodName=="run" && it.isNativeMethod }
        }
    }
    private fun holdCount():Int {
        val ids=StudioPreset.ChronosAnimeWhisperSeg.required.map { Os.stat(File(disk.models,it.name).path) }
        return File("/proc/self/fd").listFiles().orEmpty().count { f -> runCatching {
            val s=Os.stat(f.path); ids.any { it.st_dev==s.st_dev && it.st_ino==s.st_ino }
        }.getOrDefault(false) }
    }
    private fun saved(id:String) = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter { it.name.startsWith(id+".") && !it.name.endsWith(".json") }.associate { it.name to hash(it) }

    private fun scenario(pendingPause:Boolean, demuxed:Boolean = false) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("ortStopFixture")=="bounded-loop")
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        val preset=StudioPreset.ChronosAnimeWhisperSeg
        assertEquals("https://fixture.invalid/bounded-detector",preset.detector.url)
        assertEquals("https://fixture.invalid/unused-generator",preset.model.url)
        for((pin,name) in listOf(preset.detector to "detector.onnx",preset.model to "unused-generator")) {
            val src=File(qa,name); assertEquals(pin.bytes,src.length()); assertEquals(pin.sha,hash(src))
            src.copyTo(File(disk.models,pin.name))
        }
        val src=File(qa,"silence.wav")
        assertEquals(16000L,StudioMedia.wavSampleCount(src))
        val p=if (demuxed) film() else
            StudioProject("ort-stop",Uri.fromFile(src).toString(),"Detector control.wav",0,StudioMode.AUDIO,"ort-silence",1L)
        if (!demuxed) {disk.save(p);src.copyTo(disk.audioFile(p))}
        else assertTrue("Previous video demux must supply the private WAV", StudioMedia.wavSampleCount(disk.audioFile(p))>0)
        val ja=listOf(Cue(140,750,"前の編集。","007"))
        val en=StudioEnglishTrack(studioCueFingerprint(ja),"qa",0,listOf(Cue(140,750,"Earlier edit.","007")))
        disk.saveRawJapanese(p.id,listOf(Cue(90,610,"朝です。")));disk.saveCues(p.id,ja,true);disk.saveEnglish(p.id,en)
        val old=saved(p.id);assertEquals(3,old.size)
        val wav=hash(disk.audioFile(p))
        if(demuxed) {
            File(qa,"video-before").writeText(snapshotFilm(p))
            Log.i("StudioGateQA","Before detector: "+providerEvidence(p))
        }
        fun verifyCleanup() {
            assertNull(vm.state.value.liveTranscript)
            assertEquals(0,holdCount());assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
            assertEquals(wav,hash(disk.audioFile(p)));assertEquals(old,saved(p.id))
            assertEquals(ja,disk.loadCues(p.id));assertEquals(en,disk.loadEnglish(p.id))
        }
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
        app.getSharedPreferences("studio_engine",0).edit().putString("preset",preset.name).commit()
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                // Apply the same persisted preselection even if the application initialized before launch.
                if(vm.state.value.preset!=preset) ins.runOnMainSync { vm.setPreset(preset) }
                waitFor("normal project readiness"){vm.state.value.modelsReady && vm.state.value.projects.any{it.id==p.id}}
                ui.onNodeWithContentDescription("Open latest project").performClick()
                waitFor("opened project"){vm.state.value.active?.id==p.id && !vm.state.value.running}
                rerun();tap("Pipeline")
                waitFor("selected worker executing the JNI OrtSession.run"){activeNativeRun(1)}
                assertTrue(vm.state.value.stage.contains("WhisperSeg"));assertTrue(holdCount()>=2)
                if(pendingPause) {
                    tap("Pause")
                    ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    assertEquals(StudioJobControl.PAUSING,vm.state.value.jobControl)
                    assertTrue("No false Paused acknowledgment while ONNX computes",activeNativeRun(1))
                }
                val start=SystemClock.elapsedRealtime()
                tap("Stop")
                // Old code still classifies the eventual final checkpoint as cancellation, so
                // terminal UI text alone is a false positive. Check what ORT itself returned.
                waitFor("real native result",180_000){witness("exit-1")!=null}
                val elapsed=SystemClock.elapsedRealtime()-start
                val exit=requireNotNull(witness("exit-1"))
                Log.i("StudioOrtStopQA","User Stop, pendingPause="+pendingPause+", actual native result="+exit+", return observed after "+elapsed+" ms")
                assertTrue("Active ORT finished instead of terminating after UI Stop: "+exit,
                    exit.startsWith("ORT:") && exit.contains("terminat",ignoreCase=true))
                waitFor("worker classified cancellation and released models"){!vm.state.value.running}
                assertTrue(vm.state.value.info.orEmpty().contains("cancelled",true));assertNull(vm.state.value.error)
                verifyCleanup()
                if(demuxed) {assertEquals(File(qa,"video-before").readText(), snapshotFilm(p));Log.i("StudioGateQA","Stopped in the detector on the demuxed VIDEO project; cached and public WAV, original video and all three tracks unchanged.")}
                if(!pendingPause) {
                    tap("Studio");rerun();tap("Pipeline")
                    waitFor("second run inside JNI"){activeNativeRun(2)}
                    tap("Pause");ui.onNodeWithText("Pausing…").assertIsDisplayed()
                    assertEquals(StudioJobControl.PAUSING,vm.state.value.jobControl);assertTrue(activeNativeRun(2))
                    waitFor("naturally completed native graph and paused checkpoint",180_000){
                        vm.state.value.jobControl==StudioJobControl.PAUSED && witness("exit-2")=="RETURNED"
                    }
                    ui.onNodeWithText("Paused").assertIsDisplayed()
                    assertTrue(vm.state.value.running);assertTrue(holdCount()>=2);assertNull(witness("entered-3"))
                    tap("Resume");waitFor("resumed without re-running ONNX"){!vm.state.value.running}
                    assertTrue(vm.state.value.error.orEmpty().startsWith("No Japanese lines were recognized."))
                    verifyCleanup();assertNull(witness("entered-3"))
                    Log.i("StudioOrtStopQA","Fresh graph returned normally; Pause stayed pending until graph exit; Resume produced no-speech with no extra graph; all tracks and WAV unchanged; model handles released.")
                }
            } finally {
                if(vm.state.value.running) ins.runOnMainSync { vm.cancel() }
            }
        }
    }

    // These three methods are linked on purpose: one real media project survives a user Stop,
    // an actual OS process kill during its next ONNX run, and a later bad model. Do not seed a
    // replacement project in the recovery method or clear application data between phases.
    private fun film()=disk.projects().single { it.title=="Quiet.Film.日本語.mp4" && it.mode==StudioMode.VIDEO }
    private fun bytes(uri:Uri)=app.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    private fun digest(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private fun providerEvidence(p:StudioProject):String {
        val resolver=app.contentResolver
        val common=arrayOf("_id","_display_name","relative_path","is_pending","_size","mime_type","owner_package_name")
        val rows=MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        fun info(uri:Uri,selection:String?=null,args:Array<String>?=null)=runCatching {
            val projection=if(uri.path.orEmpty().contains("/file")) common+"media_type" else common
            resolver.query(uri,projection,selection,args,null)!!.use {c->
                buildList {while(c.moveToNext())add((0 until c.columnCount).joinToString(":"){c.getString(it).orEmpty()})}.toString()
            }
        }.getOrElse{it.javaClass.simpleName}
        val receipts=app.getSharedPreferences("extracted_audio_receipts",0)
        val receipt=File(qa,"video-before").takeIf{it.isFile}?.readLines()?.getOrNull(3)
            ?: receipts.all.values.filterIsInstance<String>().singleOrNull{it.startsWith("content://media/")}
        val exact=receipt?.let(Uri::parse)
        val generic=exact?.let{ContentUris.withAppendedId(rows,ContentUris.parseId(it))}
        fun readable(uri:Uri?)=uri?.let{runCatching{digest(bytes(it))}.getOrElse{t->t.javaClass.simpleName}} ?: "none"
        return "receipt="+receipt+" exact="+exact?.let{info(it)}+" exactBytes="+readable(exact)+
            " generic="+generic?.let{info(it)}+" genericBytes="+readable(generic)+
            " namedFiles="+info(rows,"_display_name LIKE ?",arrayOf("Quiet.Film.%"))+" private="+hash(disk.audioFile(p))
    }
    private fun snapshotFilm(p:StudioProject):String {
        val col=MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val id=app.contentResolver.query(col,arrayOf(MediaStore.MediaColumns._ID),
            "relative_path=? AND _display_name LIKE ? AND is_pending=0",
            arrayOf("Music/Studio Subtitle/","Quiet.Film.日本語%.wav"), null)!!.use { c ->
                if(c.count!=1) throw AssertionError("Expected one indexed public WAV, got "+c.count+". "+
                    providerEvidence(p)+"; projectOpened="+(vm.state.value.active?.id==p.id)+" screen="+vm.state.value.savedExtractedWav)
                assertTrue(c.moveToFirst());c.getLong(0)
            }
        val shared=ContentUris.withAppendedId(col,id)
        val audio=disk.audioFile(p)
        assertArrayEquals("Published WAV must match private recovery",audio.readBytes(),bytes(shared))
        return listOf(p.id,p.uri,digest(bytes(Uri.parse(p.uri))),shared.toString(),hash(audio),
            saved(p.id).toSortedMap().entries.joinToString("|"){it.key+"="+it.value}).joinToString("\n")
    }

    private fun coldInventory(phase:String,p:StudioProject) {
        val record=File(qa,"video-before").readLines()
        val receipt=Uri.parse(record[3]);val id=ContentUris.parseId(receipt)
        val fileRow=ContentUris.withAppendedId(MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),id)
        fun row(uri:Uri)=runCatching {
            app.contentResolver.query(uri,arrayOf("_id","_display_name","relative_path","is_pending","_size","mime_type"),null,null,null)!!.use {c->
                if(!c.moveToFirst()) "none" else (0 until c.columnCount).joinToString(":"){c.getString(it).orEmpty()}
            }
        }.getOrElse {it.javaClass.simpleName}
        val audio=runCatching {digest(bytes(receipt))}.getOrElse {it.javaClass.simpleName}
        // Only this CI-created row and the single neutral video are observed. No scan, retry,
        // regrant, model restore or republish is allowed to make an absent file reappear.
        val snap=runCatching {snapshotFilm(p)}.fold({if(it==record.joinToString("\n")) "matches" else "different"},{it.message.orEmpty()})
        Log.i("StudioGateQA","Media observation "+phase+" receipt="+row(receipt)+" generic="+row(fileRow)+
            " originalUriBytes="+audio+" expectedWav="+record[4]+" inventory="+snap+" screen="+vm.state.value.savedExtractedWav)
    }
    private fun openFilm(p:StudioProject) {
        waitFor("real saved video project and valid model pins"){ vm.state.value.modelsReady && vm.state.value.projects.any{it.id==p.id} }
        ui.onNodeWithContentDescription("Open latest project").performClick()
        waitFor("same video in editor"){vm.state.value.active?.id==p.id && !vm.state.value.running}
    }
    @Test fun stopOnPreviouslyDemuxedVideo() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cumulativeGate")=="video")
        scenario(true,true)
    }
    @Test fun holdNextRealVideoDetectorForExternalProcessDeath() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cumulativeGate")=="video")
        val p=film()
        coldInventory("before Activity after ordinary Stop",p)
        assertTrue(witness("exit-1").orEmpty().contains("terminat",true))
        assertTrue(File(qa,"entered-1").delete());assertTrue(File(qa,"exit-1").delete())
        ActivityScenario.launch(MainActivity::class.java).use {
            openFilm(p);coldInventory("opened saved video after ordinary Stop",p)
            assertEquals("Quiet.Film.日本語.wav",vm.state.value.savedExtractedWav)
            assertEquals(File(qa,"video-before").readText(),snapshotFilm(p))
            rerun();tap("Pipeline")
            waitFor("next real ONNX invocation"){activeNativeRun(1)}
            File(qa,"kill-active.tmp").writeText(android.os.Process.myPid().toString())
            assertTrue(File(qa,"kill-active.tmp").renameTo(File(qa,"kill-active")))
            // The external harness must actually kill this PID before the graph returns.
            SystemClock.sleep(30_000)
            fail("The external process-death checkpoint was not exercised")
        }
    }
    private fun clickPickerSave() {
        fun button(node:AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if(node==null) return null
            if(node.isEnabled && node.isVisibleToUser && node.text?.toString()?.trim().equals("Save",true)) return node
            for(i in 0 until node.childCount) button(node.getChild(i))?.let{return it}
            return null
        }
        waitFor("Android DocumentsUI Save button",25_000){
            val root=ins.uiAutomation.rootInActiveWindow
            if(root?.packageName?.toString() !in setOf("com.google.android.documentsui","com.android.documentsui")) return@waitFor false
            var node=button(root)
            while(node!=null) {
                if(node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@waitFor true
                node=node.parent
            }
            false
        }
    }
    @Test fun coldReopenDetectTamperAndExportAllThreeTracks() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("cumulativeGate")=="video")
        val p=film(); val before=File(qa,"video-before").readText()
        assertNotEquals(File(qa,"kill-active").readText(),android.os.Process.myPid().toString())
        assertNotNull(witness("entered-1"));assertNull("Killed mid-graph, not after run returned",witness("exit-1"))
        assertTrue(File(qa,"entered-1").delete())
        coldInventory("before Activity after OS kill",p)
        val preset=StudioPreset.ChronosAnimeWhisperSeg
        val f=File(disk.models,preset.detector.name);val sibling=File(disk.models,preset.model.name)
        assertEquals(preset.detector.sha,hash(f));assertEquals(preset.model.sha,hash(sibling))
        val ja=listOf(Cue(140,750,"前の編集。","007"))
        val en=listOf(Cue(140,750,"Earlier edit.","007"))
        val raw=requireNotNull(disk.rawJapaneseSrt(p.id)).readBytes()
        val folderId="primary:Download/StudioCumulativeQa"
        val authority="com.android.externalstorage.documents"
        val folder=DocumentsContract.buildDocumentUri(authority,folderId)
        val monitor=object:Instrumentation.ActivityMonitor(){
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action==Intent.ACTION_CREATE_DOCUMENT) intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,folder)
                return null // Android owns target selection, URI grant and result
            }
        }
        ins.addMonitor(monitor)
        try { ActivityScenario.launch(MainActivity::class.java).use {
            openFilm(p)
            coldInventory("opened saved video after OS kill",p)
            assertEquals("Quiet.Film.日本語.wav",vm.state.value.savedExtractedWav)
            assertEquals(before,snapshotFilm(p))
            val mtime=f.lastModified();val altered=f.readBytes().also {it[it.lastIndex]=(it.last().toInt() xor 1).toByte()}
            f.writeBytes(altered);assertTrue(f.setLastModified(mtime));assertEquals(preset.detector.bytes,f.length())
            rerun()
            waitFor("modified detector refused before inference"){!vm.state.value.running && vm.state.value.error.orEmpty().contains("integrity check",true)}
            assertTrue(vm.state.value.error.orEmpty().contains("WhisperSeg",true))
            waitFor("repair offered"){!vm.state.value.modelsReady}
            assertNull("A changed detector must never enter native ORT",witness("entered-1"))
            ui.onNodeWithContentDescription("Project tools").performClick()
            tap("Repair selected models");tap("Not now")
            assertFalse(vm.state.value.downloading);assertArrayEquals(altered,f.readBytes())
            assertEquals(preset.model.sha,hash(sibling));assertEquals(before,snapshotFilm(p))
            // From a saved editor, both the local editor menu and navigation can be labelled Export.
            // Moving through Pipeline leaves only the bottom navigation label.
            tap("Pipeline");tap("Export")
            fun save(label:String,file:String,done:String):ByteArray {
                ui.onNodeWithText(label).performScrollTo().assertIsEnabled().performClick()
                clickPickerSave()
                waitFor(label+" provider write"){!vm.state.value.running && vm.state.value.info==done}
                val uri=DocumentsContract.buildDocumentUri(authority,folderId+"/"+file)
                return bytes(uri)
            }
            val stem="Quiet.Film.日本語"
            assertEquals(ja,StudioSrtImport.parseProject(save("Save Japanese SRT",stem+".ja.srt","SRT exported.")))
            assertEquals(en,StudioSrtImport.parseProject(save("Save English SRT",stem+".en.srt","English SRT saved.")))
            assertArrayEquals(raw,save("Save Raw Japanese SRT",stem+".raw.ja.srt","Raw Japanese SRT saved."))
            assertEquals(before,snapshotFilm(p))
            assertTrue(File(app.cacheDir,"verified-speech-inputs").listFiles().orEmpty().isEmpty())
            Log.i("StudioGateQA","Cold-reopened the killed video project. Same-size detector damage with original mtime blocked before ORT; declined replacement. All three real DocumentsUI exports matched, including 007 / 140..750 ms; source and single published WAV intact.")
        } } finally { ins.removeMonitor(monitor) }
    }
    @Test fun stopDuringDetectorThenPauseResumeFreshRun() = scenario(false)
    @Test fun stopWhileDetectorPauseIsPending() = scenario(true)
}
