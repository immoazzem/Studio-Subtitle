package com.studiosubtitle

import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real MediaExtractor/MediaCodec, MediaStore, activity UI and on-disk project.
 * Each scenario below runs in a separate instrumented process on the disposable emulator. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class VideoDemuxAutosaveTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val inst get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = inst.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val resolver get() = app.contentResolver
    private val inputName = "Quiet.Film.日本語.mp4"
    private val outputName = "Quiet.Film.日本語.wav"

    private fun video(name: String): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/Studio QA fixture/"); put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,values))
        resolver.openOutputStream(uri)!!.use { out -> inst.context.assets.open("silent-video.mp4").use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null,null)
        return uri
    }
    private fun exports(name:String):List<Uri> {
        val collection=MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // Match OS collision suffixes, too: a duplicate must not escape the test.
        return resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
            "relative_path = ? AND _display_name LIKE ? AND is_pending=0",
            arrayOf("Music/Studio Subtitle/", name.removeSuffix(".wav")+"%.wav"), null)!!.use { c ->
                buildList { while(c.moveToNext()) add(ContentUris.withAppendedId(collection,c.getLong(0))) }
            }
    }
    private fun bytes(uri:Uri) = resolver.openInputStream(uri)!!.use { it.readBytes() }
    private fun idle() = ui.waitUntil(20_000) { !vm.state.value.running }
    private fun startVm(action:()->Unit) { inst.runOnMainSync { action() }; idle() }
    private fun open(uri:Uri, mode:StudioMode) {
        inst.runOnMainSync { vm.select(uri,mode) } // real URI at the system file-picker return boundary
        val idle = runCatching { ui.waitUntil(20_000) {
            val state = vm.state.value
            !state.running && (state.pick != null || state.error != null)
        } }
        val state = vm.state.value
        if (idle.isFailure || state.pick == null) {
            // Diagnostic only after failure; do not warm MediaExtractor or retry selection.
            // This test only publishes its own tiny synthetic MediaStore fixture.
            val storedBytes = runCatching { bytes(uri).size }.getOrDefault(-1)
            val direct = runCatching { StudioMedia.audioTracks(app, uri).size.toString() }
                .getOrElse { it.javaClass.simpleName + ": " + it.message }
            throw AssertionError("Synthetic media selection failed: bytes=$storedBytes, directAudioTracks=$direct, " +
                "running=" + state.running + ", downloading=" + state.downloading +
                ", stage=" + state.stage + ", error=" + state.error, idle.exceptionOrNull())
        }
        val track = state.pick!!.tracks.single()
        ui.onNodeWithText(track.label).performClick()
        val opened=runCatching { ui.waitUntil(20_000) {
            val after=vm.state.value
            !after.running && (after.active?.mode==mode || after.error!=null)
        } }
        val after=vm.state.value
        if(opened.isFailure || after.active?.mode!=mode) {
            val rows=StudioStore(app).projects().filter { it.uri==uri.toString() }.map { it.mode.name }
            val cause=Regex("(Component initialization failed|Native linkage failed): [A-Za-z0-9_.]+( \\([A-Za-z0-9_.]+\\))?").find(vm.debugLogToCopy())?.value
            throw AssertionError("Synthetic track was offered and tapped but project did not open: " +
                "mode=$mode, index=" + track.index + ", pickStillVisible=" + (after.pick!=null) +
                ", running=" + after.running + ", downloading=" + after.downloading +
                ", stage=" + after.stage + ", error=" + after.error + ", storedModes=$rows, component=$cause",
                opened.exceptionOrNull())
        }
    }
    private fun savedProject() = StudioStore(app).projects().single { it.title==inputName && it.mode==StudioMode.VIDEO }
    private fun tap(text:String) = ui.onNodeWithText(text).performScrollTo().performClick()
    private fun openSaved() { val p=savedProject(); startVm { vm.open(p) }; assertEquals(p.id, vm.state.value.active?.id) }
    private fun namedExport(p:StudioProject, name:String):Uri {
        val results=exports(name)
        assertEquals("One published WAV must exist after demux before ASR",1,results.size)
        assertEquals(name,vm.state.value.savedExtractedWav)
        assertArrayEquals(StudioStore(app).audioFile(p).readBytes(),bytes(results.single()))
        return results.single()
    }
    @Test fun freshInstallTrackSelectionOpensNeutralVideoBeforeAnyArchive() {
        val uri=video("Fresh.Media.Probe.mp4")
        ActivityScenario.launch(MainActivity::class.java).use { open(uri,StudioMode.VIDEO) }
    }
    @Test fun ordinaryVideoPublishesBeforeRecognitionWithoutDuplicates() {
        val uri=video("Pipeline.Sample.mp4"); val before=bytes(uri)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(uri,StudioMode.VIDEO);val p=vm.state.value.active!!
            startVm { vm.start() }
            assertTrue(vm.state.value.error.orEmpty(),vm.state.value.error.orEmpty().contains("speech models"))
            assertTrue(StudioMedia.wavSampleCount(StudioStore(app).audioFile(p))>0)
            val shared=namedExport(p,"Pipeline.Sample.wav")
            startVm { vm.start() }; assertEquals(shared,namedExport(p,"Pipeline.Sample.wav"))
            // Same source, revision and selected track in Extract Audio must not duplicate the WAV.
            open(uri,StudioMode.EXTRACT); val extract=vm.state.value.active!!
            assertEquals(shared,namedExport(extract,"Pipeline.Sample.wav"))
            startVm { vm.start() }; assertEquals(shared,namedExport(extract,"Pipeline.Sample.wav"))
            assertArrayEquals(before,bytes(uri))
        }
    }
    @Test fun modelFreeProjectSaves() {
        val input=video(inputName)
        ActivityScenario.launch(MainActivity::class.java).use {
            open(input,StudioMode.VIDEO)
            tap("Extract and save WAV");idle()
            assertNull(vm.state.value.error,vm.state.value.error)
            namedExport(savedProject(),outputName)
            ui.onNodeWithText("Delete saved WAV").assertExists()
        }
    }
    @Test fun freshProcessDeletesOnlyPublishedWav() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openSaved()
            val p=savedProject(); val input=Uri.parse(p.uri); val original=bytes(input); val cache=StudioStore(app).audioFile(p)
            val cached=cache.readBytes(); namedExport(p,outputName)
            tap("Delete saved WAV");ui.onNodeWithText("Cancel").performClick()
            namedExport(p,outputName)
            tap("Delete saved WAV");ui.onNodeWithText("Delete WAV").performClick();idle()
            ui.waitUntil(10_000){ vm.state.value.savedExtractedWav==null }
            assertTrue(exports(outputName).isEmpty());ui.onNodeWithText("Save WAV").assertExists()
            assertArrayEquals(original,bytes(input));assertArrayEquals(cached,cache.readBytes())
        }
    }
    @Test fun freshProcessRestoresFromCacheWithoutTranscribing() {
        ActivityScenario.launch(MainActivity::class.java).use {
            openSaved();val p=savedProject();val cache=StudioStore(app).audioFile(p);val modified=cache.lastModified()
            assertTrue(vm.state.value.hasAudio);assertNull(vm.state.value.savedExtractedWav)
            // A later recognition attempt must not undo an explicit Delete.
            startVm { vm.start() };assertTrue(exports(outputName).isEmpty())
            tap("Save WAV");idle();namedExport(p,outputName)
            assertNull(vm.state.value.error,vm.state.value.error)
            assertEquals(modified,cache.lastModified());assertFalse(StudioStore(app).hasCues(p.id))
        }
    }
    @Test fun audioInputIsNotAutomaticallyRepublished() {
        val uri=video("AudioImport.Control.mp4")
        ActivityScenario.launch(MainActivity::class.java).use {
            open(uri,StudioMode.AUDIO);startVm { vm.start() }
            assertTrue(vm.state.value.hasAudio);assertTrue(exports("AudioImport.Control.wav").isEmpty())
        }
    }

    @Test fun savedEditorDeletesAndRestoresWithoutChangingEitherSubtitleTrack() {
        val p=savedProject(); val store=StudioStore(app)
        val edited=listOf(Cue(10,800,"Edited cue"));val raw=listOf(Cue(5,900,"Original cue"))
        val en=StudioEnglishTrack(studioCueFingerprint(edited),"test",0,listOf(Cue(10,800,"English cue")))
        store.saveCues(p.id,edited);store.saveRawJapanese(p.id,raw);store.saveEnglish(p.id,en)
        val rawBefore=store.rawJapaneseSrt(p.id);val cache=store.audioFile(p);val preBytes=cache.readBytes()
        ActivityScenario.launch(MainActivity::class.java).use {
            openSaved()
            ui.onNodeWithContentDescription("Project tools").performClick()
            ui.onNodeWithText("Delete saved WAV").performClick()
            ui.onNodeWithText("Delete WAV").performClick()
            ui.waitUntil(20_000) { !vm.state.value.running && vm.state.value.savedExtractedWav==null }
            assertTrue(exports(outputName).isEmpty())
            ui.onNodeWithContentDescription("Project tools").performClick()
            ui.onNodeWithText("Save WAV").performClick()
            ui.waitUntil(20_000) { !vm.state.value.running && vm.state.value.savedExtractedWav!=null }
            namedExport(p,outputName)
            assertArrayEquals(preBytes,cache.readBytes())
            assertEquals(edited,store.loadCues(p.id));assertEquals(rawBefore,store.rawJapaneseSrt(p.id))
            assertEquals(en,store.loadEnglish(p.id))
        }
    }

    // Recreate and persist the exact Android state left by a process death during streaming:
    // one private project + a receipted IS_PENDING public row with only a few bytes.
    @Test fun stageInterruptedPublicWrite() {
        val uri=video("Interrupted.mp4")
        ActivityScenario.launch(MainActivity::class.java).use {
            open(uri,StudioMode.EXTRACT);val receiptKey=vm.state.value.active!!.id
            open(uri,StudioMode.VIDEO)
            val values=ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME,"Interrupted.wav");put(MediaStore.MediaColumns.MIME_TYPE,"audio/wav")
                put(MediaStore.MediaColumns.RELATIVE_PATH,"Music/Studio Subtitle/");put(MediaStore.MediaColumns.IS_PENDING,1)
            }
            val pending=requireNotNull(resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),values))
            resolver.openOutputStream(pending)!!.use { stream -> stream.write(byteArrayOf(1,2,3)) }
            assertTrue(app.getSharedPreferences("extracted_audio_receipts",0).edit().putString(receiptKey,pending.toString()).commit())
            assertTrue(exports("Interrupted.wav").isEmpty())
        }
    }
    @Test fun freshProcessRecoversInterruptedPublicWrite() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val p=StudioStore(app).projects().single{it.title=="Interrupted.mp4" && it.mode==StudioMode.VIDEO}
            val oldKey=StudioStore(app).projects().single{it.title==p.title && it.mode==StudioMode.EXTRACT}.id
            val old=Uri.parse(app.getSharedPreferences("extracted_audio_receipts",0).getString(oldKey,null)!!)
            val original=bytes(Uri.parse(p.uri))
            startVm { vm.open(p) };assertNull(vm.state.value.savedExtractedWav)
            startVm { vm.start() }
            assertTrue(vm.state.value.error.orEmpty().contains("speech models")); val new=namedExport(p,"Interrupted.wav")
            assertNotEquals(old,new)
            assertEquals(0,resolver.query(old,arrayOf(MediaStore.MediaColumns._ID),null,null,null)!!.use{c->c.count})
            assertArrayEquals(original,bytes(Uri.parse(p.uri)))
        }
    }
}
