package com.studiosubtitle

import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The release media worker and real FireRed native detector see three seconds of digital silence.
 * Only the ASR descriptor is replaced; the speech control verifies that the placeholder cannot decode. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class NoSpeechRecoveryJourneyTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private val disk get() = StudioStore(app)
    private val vm get() = app.studio
    private val keptJa = listOf(Cue(200,800,"前の編集。","078"))
    private val keptEn = StudioEnglishTrack(studioCueFingerprint(keptJa),"previous",0,
        listOf(Cue(200,800,"Earlier edit.","078")))
    private fun hash(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun wav(): ByteArray {
        val n=3*16000
        return ByteBuffer.allocate(44+2*n).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+2*n).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(2*n).array()
    }
    private fun fixtures() {
        val pinFixture = InstrumentationRegistry.getArguments().getString("noSpeechFixture")
        assumeTrue(pinFixture in listOf("real-firered","speech-integrity"))
        assertEquals("x86_64",Build.SUPPORTED_ABIS.first())
        val vad=StudioModels.vad; val speech=StudioModels.speech
        assertEquals(2357952L,vad.bytes)
        val asr = if(pinFixture == "speech-integrity") {
            assertEquals("http://127.0.0.1:38375/speech.bin",speech.url); qaSpeech
        } else { assertEquals("https://fixture.invalid/speech",speech.url);speech.name.toByteArray() }
        assertEquals(asr.size.toLong(),speech.bytes);assertEquals(speech.sha,hash(asr))
        val real = File(app.cacheDir,"recovery-vad.gguf")
        assertEquals(vad.bytes,real.length())
        assertEquals(vad.sha,hash(real.readBytes()))
        real.copyTo(File(disk.models,vad.name))
        File(disk.models,speech.name).writeBytes(asr)
        app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit()
    }
    private fun snapshot(p: StudioProject) = File(app.filesDir,"studio/projects").listFiles().orEmpty()
        .filter { it.name.startsWith(p.id+".") && !it.name.endsWith(".json") }
        .associate { it.name to hash(it.readBytes()) }
    private fun project(w: ByteArray = wav()): StudioProject {
        val file=File(app.cacheDir,"Quiet.wav").apply { writeBytes(w) }
        val p=StudioProject("quiet-project",Uri.fromFile(file).toString(),"Quiet.wav",0,StudioMode.AUDIO,"quiet-fixture",1L)
        disk.save(p); disk.audioFile(p).writeBytes(w)
        assertEquals((w.size - 44L) / 2,StudioMedia.wavSampleCount(disk.audioFile(p)))
        return p
    }
    private fun await(label:String, ready:()->Boolean) {
        val until=SystemClock.elapsedRealtime()+30_000
        while(!ready()) {
            if(SystemClock.elapsedRealtime()>=until) throw AssertionError("Timed out: "+label)
            SystemClock.sleep(30)
        }
    }
    private fun open(p: StudioProject) {
        await("model and project listed") { vm.state.value.modelsReady && vm.state.value.projects.any{it.id==p.id} }
        ui.onNodeWithContentDescription("Open latest project").performClick()
        await("normal project open") { vm.state.value.active?.id==p.id && !vm.state.value.running }
    }
    private fun run(label:String, scroll:Boolean=false) {
        val previous=vm.state.value.jobStartedMs
        val action=ui.onNodeWithText(label)
        if(scroll) action.performScrollTo()
        action.performClick()
        await("media task started and finished") {
            vm.state.value.jobStartedMs>previous && !vm.state.value.running
        }
    }
    private fun detectorOnly() {
        val trace=vm.state.value.jobTrace.map{it.label}
        assertTrue("The normal speech detector must actually run",trace.any{it.startsWith("Detecting speech")})
        assertFalse("This fixture cannot decode speech",trace.any{it.startsWith("Loading Whisper") || it.startsWith("Transcribing Japanese")})
        assertNull(vm.state.value.liveTranscript)
    }
    private fun savedRerun(edited: Boolean) {
        fixtures()
        val p=project()
        disk.saveRawJapanese(p.id,listOf(Cue(100,600,"元の字幕。")))
        disk.saveCues(p.id,if(edited) keptJa else emptyList(),true)
        if(edited) disk.saveEnglish(p.id,keptEn)
        val before=snapshot(p)
        assertEquals(if(edited) 3 else 2,before.size)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(p)
            ui.onNodeWithContentDescription("Project tools").performClick()
            ui.onNodeWithText("Transcribe again").performClick()
            run("Run again"); detectorOnly()
            assertEquals("An empty rerun changed saved track files",before,snapshot(p))
            assertArrayEquals(wav(),disk.audioFile(p).readBytes())
            assertEquals(if(edited) keptJa else emptyList<Cue>(),vm.state.value.cues)
            assertTrue(vm.state.value.savedCues); assertTrue(vm.state.value.hasRawJapanese)
            assertEquals(if(edited) keptEn else null,disk.loadEnglish(p.id))
            assertFalse(vm.state.value.englishStale)
            assertTrue("Rerun must explain what was kept",vm.state.value.error.orEmpty().contains("Your saved subtitles were kept."))
            ui.onNodeWithContentDescription("Project tools").assertExists()
            Log.i("StudioRecoveryQA",if(edited) "Actual detector: edited Japanese, original and English were kept byte-identical." else "Actual detector: raw-only original was kept byte-identical.")
        }
    }
    @Test fun emptyRerunKeepsEditedJapaneseRawAndEnglish() = savedRerun(true)
    @Test fun emptyRerunKeepsRawOnlyOriginal() = savedRerun(false)
    @Test fun emptyFirstRunOffersSameAudioAgainWithoutPhantomCues() {
        fixtures(); val p=project()
        ActivityScenario.launch(MainActivity::class.java).use {
            open(p)
            repeat(2) {
                run("Transcribe saved audio",true); detectorOnly()
                assertTrue("A first run with no speech published empty track files",snapshot(p).isEmpty())
                assertFalse(disk.hasCues(p.id)); assertFalse(vm.state.value.savedCues); assertFalse(vm.state.value.hasRawJapanese)
                assertNull(disk.loadEnglish(p.id)); assertArrayEquals(wav(),disk.audioFile(p).readBytes())
                assertTrue(vm.state.value.error.orEmpty().contains("No Japanese lines were recognized."))
                ui.onNodeWithText("Transcribe saved audio").assertExists()
            }
            Log.i("StudioRecoveryQA","Two actual no-speech runs left the recovery audio and retry action, with zero subtitle files.")
        }
    }
    @Test fun actualSpeechReachesUnavailableAsrAndKeepsSavedTracks() {
        fixtures()
        val source=File(app.cacheDir,"permitted-neutral.wav")
        assertEquals(144000L,StudioMedia.wavSampleCount(source))
        val p=project(source.readBytes())
        disk.saveRawJapanese(p.id,listOf(Cue(100,600,"元の字幕。")))
        disk.saveCues(p.id,keptJa,true);disk.saveEnglish(p.id,keptEn)
        val before=snapshot(p);assertEquals(3,before.size)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(p)
            ui.onNodeWithContentDescription("Project tools").performClick()
            ui.onNodeWithText("Transcribe again").performClick()
            run("Run again")
            val trace=vm.state.value.jobTrace.map{it.label}
            assertTrue(trace.any{it.startsWith("Detecting speech")})
            assertTrue("Real detector must distinguish this permitted speech from silence",
                trace.any{it.startsWith("Loading Whisper")})
            assertTrue(vm.state.value.error.orEmpty().contains("open the selected Whisper-family model"))
            assertNull(vm.state.value.liveTranscript);assertEquals(before,snapshot(p))
            assertEquals(keptJa,disk.loadCues(p.id));assertEquals(keptEn,disk.loadEnglish(p.id))
            Log.i("StudioRecoveryQA","Permitted nine-second speech reached ASR load, failed closed on the QA placeholder, and kept all saved tracks.")
        }
    }
    @Test fun legacyEmptyCheckpointInQueueReallyRetriesInsteadOfClaimingComplete() {
        fixtures()
        val resolver=app.contentResolver; val name="Queue silence.wav"; val bytes=wav()
        val values=ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME,name);put(MediaStore.MediaColumns.MIME_TYPE,"audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Music/Studio QA fixture/");put(MediaStore.MediaColumns.IS_PENDING,1)
        }
        val uri=checkNotNull(resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,values))
        try {
            checkNotNull(resolver.openOutputStream(uri)).use{it.write(bytes)}
            resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null)
            val track=StudioMedia.audioTracks(app,uri).single()
            val key=disk.fingerprint(uri);val id=hash((key+":"+track.index+":AUDIO").toByteArray())
            val p=StudioProject(id,uri.toString(),name,track.index,StudioMode.AUDIO,key,1)
            // Seed an old-version saved [] and zero-byte raw SRT; no personal media or cross-app grants.
            disk.save(p);disk.saveCues(id,emptyList(),true);disk.saveRawJapanese(id,emptyList());disk.audioFile(p).writeBytes(bytes)
            val before=snapshot(p);assertEquals(2,before.size)
            // Restored queue entry, as on a cold app launch. Run/Retry/Open use ordinary UI controls.
            val entry=runBlocking { StudioQueueStore(app).enqueue(uri,name,StudioQueueMode.AUDIO) }
            ActivityScenario.launch(MainActivity::class.java).use {
                open(p)
                assertFalse("An old empty cue marker must not open a blank editor",vm.state.value.savedCues)
                ui.onNodeWithText("Transcribe saved audio").assertExists()
                ui.onNodeWithText("Queue").performClick()
                for(attempt in 1..2) {
                    ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Run queue"))
                    run("Run queue")
                    val e=vm.batchEntries.value.single { it.id==entry.id }
                    assertEquals("No output is retryable, not complete",StudioQueueStatus.FAILED,e.status)
                    assertEquals(attempt,e.attempts);assertNull(e.projectId)
                    assertTrue(e.error.orEmpty().contains("No Japanese lines were recognized."));detectorOnly()
                    ui.onNodeWithText("Open subtitles").assertDoesNotExist()
                    ui.onAllNodes(hasScrollAction()).onFirst().performScrollToNode(hasText("Retry"))
                    val retry=ui.onNodeWithText("Retry");retry.assertIsDisplayed()
                    if(attempt==1) { retry.performClick();await("queued for retry"){vm.batchEntries.value.single().status==StudioQueueStatus.QUEUED} }
                }
                assertEquals(before,snapshot(p));assertArrayEquals(bytes,disk.audioFile(p).readBytes())
                Log.i("StudioRecoveryQA","Legacy empty markers reopened without a blank editor; Queue Run and Retry both used the actual detector and offered Retry, never Open subtitles.")
            }
        } finally { resolver.delete(uri,null,null) }
    }

    private val qaSpeech get() = ByteArray(393229) { (it * 13 + 7).toByte() }
    private val installedSpeech get() = File(disk.models, StudioModels.speech.name)
    private val installedVad get() = File(disk.models, StudioModels.vad.name)
    private fun changed(bytes: ByteArray, offset: Int) = bytes.clone().also { it[offset]=(it[offset].toInt() xor 1).toByte() }
    private fun pinProblem(detector: Boolean) {
        val msg=vm.state.value.error.orEmpty()
        assertTrue("Expected a pin failure before opening native, got: "+msg, msg.contains("integrity check",true))
        assertTrue("Must name the affected component: "+msg,msg.contains(if(detector) "FireRed" else "Whisper Turbo",true))
        assertFalse("No detector or decoder may start with an unchecked set",
            vm.state.value.jobTrace.any { it.label.startsWith("Detecting speech") || it.label.startsWith("Loading Whisper") })
        await("repair became available"){!vm.state.value.modelsReady}
        assertFalse(vm.state.value.downloading)
    }
    private fun selectedProject(p: StudioProject) {
        await("fixture is listed"){vm.state.value.projects.any { it.id==p.id }}
        ui.onNodeWithContentDescription("Open latest project").performClick()
        await("ordinary editor is open"){vm.state.value.active?.id==p.id && !vm.state.value.running}
    }
    private fun retryRecognition() {
        ui.onNodeWithContentDescription("Project tools").performClick()
        ui.onNodeWithText("Transcribe again").assertIsEnabled().performClick()
        run("Run again")
    }
    private fun repairDialog() {
        ui.onNodeWithContentDescription("Project tools").performClick()
        ui.onNodeWithText("Repair selected models").performClick()
        ui.onNodeWithText("Replace damaged speech models?").assertIsDisplayed()
    }
    private fun integrityCase(detector:Boolean, repair:String="decline", truncated:Boolean=false) {
        fixtures()
        val media=File(app.cacheDir,"permitted-neutral.wav").readBytes()
        val p=project(media)
        disk.saveRawJapanese(p.id,listOf(Cue(100,600,"元の字幕。")))
        disk.saveCues(p.id,keptJa,true);disk.saveEnglish(p.id,keptEn)
        val before=snapshot(p);assertEquals(3,before.size)
        val target=if(detector) installedVad else installedSpeech
        val sibling=if(detector) installedSpeech else installedVad
        val siblingBytes=sibling.readBytes();val good=target.readBytes()
        val bad=if(truncated) good.copyOf(129) else changed(good,if(detector) 0 else good.lastIndex)
        target.writeBytes(bad)
        fun inspect(label:String) {
            val st=android.system.Os.lstat(target.path)
            val state=vm.state.value
            val pin=if(detector) StudioModels.vad else StudioModels.speech
            Log.i("StudioSpeechQA","REPAIR_DIAGNOSTIC "+label+" installed="+StudioSpeechFiles.state(disk.models,pin)+
                " ready="+state.modelsReady+" needs="+state.damagedSpeechModels.size+" good="+target.readBytes().contentEquals(good)+
                " previous="+target.readBytes().contentEquals(bad)+" downloading="+state.downloading+" error="+state.error+
                " info="+state.info+" trace="+state.jobTrace.joinToString(" | "){it.label}+
                " identity="+listOf(st.st_dev,st.st_ino,st.st_mode,st.st_size,st.st_mtim.tv_sec,st.st_mtim.tv_nsec,st.st_ctim.tv_sec,st.st_ctim.tv_nsec))
        }
        fun kept() {
            assertEquals(before,snapshot(p));assertArrayEquals(media,disk.audioFile(p).readBytes())
            assertEquals(keptJa,disk.loadCues(p.id));assertEquals(keptEn,disk.loadEnglish(p.id))
            assertArrayEquals(siblingBytes,sibling.readBytes())
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            selectedProject(p)
            if(!truncated) { retryRecognition();pinProblem(detector) }
            kept();assertArrayEquals(bad,target.readBytes())
            inspect("before-"+repair);repairDialog()
            if(repair=="decline") {
                ui.onNodeWithText("Not now").performClick();assertFalse(vm.state.value.downloading)
                assertArrayEquals(bad,target.readBytes());kept()
            } else {
                ui.onNodeWithText("Replace model files").performClick()
                if(repair=="good") {
                    try {
                        await("the verified Android transfer installed the correct bytes"){ !vm.state.value.downloading && vm.state.value.modelsReady && target.readBytes().contentEquals(good) }
                    } finally { inspect("after-good") }
                    kept();retryRecognition()
                    assertTrue("A valid pin must reach the true native Whisper loader, even though the ASR fixture is not weights: "+vm.state.value.error,
                        vm.state.value.error.orEmpty().contains("open the selected Whisper-family model"))
                    assertTrue(vm.state.value.jobTrace.any { it.label.startsWith("Detecting speech") })
                    assertTrue(vm.state.value.jobTrace.any { it.label.startsWith("Loading Whisper") })
                    assertTrue(vm.state.value.modelsReady)
                } else {
                    await("bad server bytes rejected"){ !vm.state.value.downloading && vm.state.value.error.orEmpty().contains("did not pass verification") }
                    inspect("after-bad");assertArrayEquals(bad,target.readBytes());assertFalse(vm.state.value.modelsReady)
                    assertFalse(disk.models.listFiles().orEmpty().any { it.name.endsWith(".part") })
                }
                kept()
            }
            Log.i("StudioSpeechQA","PASS "+(if(detector) "FireRed" else "Whisper Turbo")+" "+repair+" truncated="+truncated+"; WAV, raw/edited Japanese, previous English and unaffected model byte-identical.")
        }
    }
    @Test fun changedAsrRejectedAndDeclineMakesNoRequest()=integrityCase(false)
    @Test fun changedFireRedRejectedBeforeRealDetectorOpens()=integrityCase(true)
    @Test fun truncatedFireRedOffersExplicitRepairWithoutDownloading()=integrityCase(true,truncated=true)
    @Test fun confirmedRepairReplacesOnlyCorruptAsrAndReachesRealNativeLoader()=integrityCase(false,"good")
    @Test fun badRepairResponseDoesNotOverwriteDamagedDetector()=integrityCase(true,"bad")
    @Test fun validSplitLegacyAndPrimaryArePreferredToDownloading() {
        fixtures();val p=project()
        val old=File(disk.legacyModels,StudioModels.vad.name)
        assertTrue(disk.legacyModels.mkdirs()||disk.legacyModels.isDirectory)
        val valid=installedVad.readBytes();old.writeBytes(valid);val corrupt=changed(valid,0);installedVad.writeBytes(corrupt)
        ActivityScenario.launch(MainActivity::class.java).use {
            selectedProject(p);run("Transcribe saved audio",true)
            assertTrue("A verified alternate FireRed plus the independent primary ASR must be usable without network: "+vm.state.value.error,
                vm.state.value.error.orEmpty().contains("No Japanese lines were recognized."))
            assertTrue("A verified local legacy fallback must be recorded in the pipeline", vm.state.value.jobTrace.any{it.label.contains("legacy copy",true)})
            detectorOnly();assertArrayEquals(corrupt,installedVad.readBytes());assertArrayEquals(valid,old.readBytes())
            assertTrue(snapshot(p).isEmpty());Log.i("StudioSpeechQA","PASS verified legacy real FireRed plus primary ASR; neither copy changed or downloaded.")
        }
    }
    @Test fun previousVerifiedBytesAreCheckedAgainEvenWithRestoredMtime() {
        fixtures();val p=project()
        ActivityScenario.launch(MainActivity::class.java).use {
            selectedProject(p);run("Transcribe saved audio",true);detectorOnly()
            assertTrue(vm.state.value.error.orEmpty().contains("No Japanese lines were recognized."))
            val time=installedSpeech.lastModified()
            java.io.RandomAccessFile(installedSpeech,"rw").use{ it.seek(qaSpeech.lastIndex.toLong());it.write(qaSpeech.last().toInt() xor 1) }
            assertTrue(installedSpeech.setLastModified(time));assertEquals(time,installedSpeech.lastModified())
            run("Transcribe saved audio",true);pinProblem(false);assertTrue(snapshot(p).isEmpty())
            assertArrayEquals(wav(),disk.audioFile(p).readBytes());Log.i("StudioSpeechQA","PASS previous successful check did not authorize a later same-size edit with restored mtime.")
        }
    }

    @Test fun allSelectablePresetsDetectorsTimingsAndSecondPassUseTheInstalledPin() {
        fixtures()
        val all=StudioPreset.allFiles
        assertEquals(14,all.size);assertEquals(13,StudioPreset.entries.size)
        val bytes=all.associateWith { model ->
            val good=when(model) {
                StudioModels.speech -> qaSpeech
                StudioModels.vad -> installedVad.readBytes()
                StudioModels.whisperSeg -> File(app.cacheDir,"structural-whisperseg.onnx").readBytes()
                else -> model.name.toByteArray()
            }
            assertEquals(model.bytes,good.size.toLong());assertEquals(model.sha,hash(good));good
        }
        fun put(model:StudioModels.Model,b:ByteArray) {
            val tmp=File.createTempFile("matrix-",".tmp",disk.models)
            tmp.writeBytes(b);assertTrue(tmp.renameTo(File(disk.models,model.name)))
        }
        for((model,good) in bytes) put(model,good)
        val p=project()
        ActivityScenario.launch(MainActivity::class.java).use {
            selectedProject(p)
            var checked=0
            fun one(first:StudioPreset, culprit:StudioModels.Model, second:StudioPreset?=null, timing:Boolean=false) {
                val good=bytes.getValue(culprit)
                val bad=changed(good,good.lastIndex);put(culprit,bad)
                inst.runOnMainSync {
                    vm.setPreset(first);vm.setSecondPreset(second)
                    if(timing) vm.selectChronosCombinedTiming() else vm.setChronosAlignment(false)
                }
                await("local candidates for "+first.name) { vm.state.value.modelsReady && vm.state.value.preset==first && vm.state.value.secondPreset==second }
                run("Transcribe saved audio",true)
                val error=vm.state.value.error.orEmpty()
                assertTrue("expected pre-native pin failure for "+first.name+" / "+culprit.name+"; got "+error,error.contains("integrity check",true))
                await("only bad model is offered for repair") { !vm.state.value.modelsReady }
                assertFalse(vm.state.value.jobTrace.any{it.label.startsWith("Detecting speech")||it.label.startsWith("Loading ")})
                assertArrayEquals(bad,File(disk.models,culprit.name).readBytes())
                assertTrue(snapshot(p).isEmpty());assertFalse(vm.state.value.downloading);put(culprit,good);checked++
            }
            StudioPreset.entries.forEach { one(it,it.model) }
            one(StudioPreset.ChronosAnimeWhisperSeg,StudioModels.whisperSeg)
            one(StudioPreset.ChronosQwenQ4,StudioModels.japaneseAligner,timing=true)
            one(StudioPreset.ChronosQwenWhisperSeg,StudioModels.whisperTimer,timing=true)
            one(StudioPreset.TurboQ8,StudioPreset.KotobaQ5.model,StudioPreset.KotobaQ5)
            assertEquals(17,checked);assertArrayEquals(wav(),disk.audioFile(p).readBytes())
            Log.i("StudioSpeechQA","PASS 17 ordinary Transcribe starts: all 13 selectable presets, WhisperSeg, forced-alignment, Whisper Small timing and second-pass-only weight. No decoder, no output, no network.")
        }
    }

    @Test fun realOrtLoadsCanonicalVerifiedSingleFileAlias() {
        fixtures()
        val detector=File(app.cacheDir,"structural-whisperseg.onnx").readBytes()
        assertEquals(StudioModels.whisperSeg.sha,hash(detector))
        File(disk.models,StudioModels.whisperSeg.name).writeBytes(detector)
        val asr=StudioPreset.ChronosAnimeWhisperSeg.model
        File(disk.models,asr.name).writeBytes(asr.name.toByteArray())
        val p=project()
        ActivityScenario.launch(MainActivity::class.java).use {
            selectedProject(p);inst.runOnMainSync { vm.setPreset(StudioPreset.ChronosAnimeWhisperSeg) }
            await("structural detector candidate") { vm.state.value.modelsReady && vm.state.value.preset==StudioPreset.ChronosAnimeWhisperSeg }
            run("Transcribe saved audio",true)
            assertTrue("Expected real ORT to produce only the declared constant negative logits, got: "+vm.state.value.error,
                vm.state.value.error.orEmpty().contains("No Japanese lines were recognized."))
            assertTrue(vm.state.value.jobTrace.any{it.label.contains("WhisperSeg") && it.label.startsWith("Detecting speech")})
            assertFalse(vm.state.value.jobTrace.any{it.label.startsWith("Loading ")})
            assertTrue(snapshot(p).isEmpty());Log.i("StudioSpeechQA","PASS Android ONNX Runtime actually opened and ran a verified, canonical single-file alias; structural constant logits only, no real WhisperSeg weights.")
        }
    }
    @Test fun swapCannotRerouteHeldInputAndTemporaryLinksAreRemoved() {
        fixtures();val pin=StudioModels.speech;val original=installedSpeech;val good=original.readBytes()
        var aliases:File?=null;var sawOriginal=false
        try {
            kotlinx.coroutines.runBlocking {
                StudioSpeechFiles.withModels(app.cacheDir,disk.models,disk.legacyModels,listOf(pin),{},{_,_->}) { dir,current ->
                    aliases=dir;val link=File(dir,pin.name);assertTrue(android.system.Os.readlink(link.path).startsWith("/proc/self/fd/"))
                    val newer=File(disk.models,"replacement").apply{writeBytes(changed(good,0))}
                    assertTrue(newer.renameTo(original));assertArrayEquals(good,link.readBytes());sawOriginal=true
                    current()
                }
            }
            fail("The changed original filename must not authorize a subtitle commit")
        } catch(e:java.io.IOException){assertTrue("expected file-identity failure, got "+e.message,e.message.orEmpty().contains("changed while in use"))}
        assertTrue(sawOriginal);assertFalse(checkNotNull(aliases).exists());assertArrayEquals(changed(good,0),original.readBytes())
        Log.i("StudioSpeechQA","PASS native alias retained the original inode after rename; final guard refused publication and removed only the temporary links.")
    }
    @Test fun cancellationAndReadFailureNeverAuthorizeDamageOrOutput() {
        fixtures()
        for(stop in listOf(true,false)) {
            var calls=0;var entered=false
            try {
                kotlinx.coroutines.runBlocking {
                    StudioSpeechFiles.withModels(app.cacheDir,disk.models,disk.legacyModels,listOf(StudioModels.speech),{
                        if(++calls==5) { if(stop) throw kotlinx.coroutines.CancellationException("stop")
                            else throw java.io.IOException("transient input") }
                    },{_,_->}) { _,_-> entered=true }
                }
                fail("incomplete check accepted")
            } catch(e:kotlinx.coroutines.CancellationException){ assertTrue(stop) }
              catch(e:java.io.IOException){ assertFalse(stop);assertTrue(e.message.orEmpty().contains("retry transcription")) }
            assertFalse(entered);assertEquals(StudioSpeechFiles.State.CANDIDATE,StudioSpeechFiles.state(disk.models,StudioModels.speech))
            assertArrayEquals(qaSpeech,installedSpeech.readBytes())
        }
        Log.i("StudioSpeechQA","PASS stopped and inconclusive local reads did not reach a loader, mark a model corrupt, or request replacement.")
    }

    @Test fun alteredVerifiedStagingCannotReplaceTheInstalledFile() {
        fixtures();val pin=StudioModels.speech;val expected=installedSpeech.readBytes()
        // Private test paths, same publication helper as actual Android Downloads. The body
        // changes exactly the path that was hashed, before the last atomic-rename guard.
        val stage=File(app.cacheDir,"speech-publish.part").apply { writeBytes(expected) }
        val previous=File(app.cacheDir,"keep-installed").apply { writeText("previous installation") }
        val publish=checkNotNull(StudioSpeechFiles.stagedPublisher(stage,pin))
        stage.inputStream().use { VerifiedModelCopy.verify(it,pin.bytes,pin.sha) }
        val changed=changed(expected,0)
        File(app.cacheDir,"new-stage").apply{ writeBytes(changed);assertTrue(renameTo(stage)) }
        assertFalse(publish(previous));assertEquals("previous installation",previous.readText())
        assertArrayEquals(changed,stage.readBytes())
        val link=File(app.cacheDir,"stage-link");android.system.Os.symlink(installedSpeech.path,link.path)
        assertNull(StudioSpeechFiles.stagedPublisher(link,pin))
        Log.i("StudioSpeechQA","PASS changed stage after checksum and symlink stage could not replace an installed file.")
    }

    @Test fun repairConsentIsForExactOldContentNotMutableStorageMetadata() {
        fixtures();val pin=StudioModels.speech
        val file=File(app.cacheDir,"old-approved").apply{writeBytes(changed(qaSpeech,0))}
        val original=checkNotNull(StudioSpeechFiles.replacementToken(file,pin) {})
        val t=file.lastModified();android.system.Os.chmod(file.path,384)
        assertEquals(original,StudioSpeechFiles.replacementToken(file,pin) {})
        val sameBytes=File(app.cacheDir,"same-old").apply { writeBytes(changed(qaSpeech,0)) }
        assertTrue(sameBytes.renameTo(file))
        assertEquals("the same old bytes remain authorized across storage metadata changes",original,StudioSpeechFiles.replacementToken(file,pin) {})
        file.writeBytes(changed(qaSpeech,1));assertTrue(file.setLastModified(t))
        assertNotEquals("different bad bytes of the same length require a new choice",original,StudioSpeechFiles.replacementToken(file,pin) {})
        Log.i("StudioSpeechQA","PASS repair consent survived mode/identity churn for the same old bytes, not a different same-sized file.")
    }
}
