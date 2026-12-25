package com.studiosubtitle

import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import org.junit.Assert.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

open class ArchiveQaFixture {
    protected val app get() = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as StudioApplication
    protected val inst get()=InstrumentationRegistry.getInstrumentation()
    protected val folderId="primary:Download/StudioProjectQa"
    protected val folderUri get()=DocumentsContract.buildDocumentUri("com.android.externalstorage.documents",folderId)
    protected val title="Morning QA.srt"
    protected val original="0009\r\n00:00:03,011 --> 00:00:05,007\r\n午後。\r\n\r\n2\r\n00:00:00,053 --> 00:00:03,319\r\n朝。\r\n"
    protected val raw get()=byteArrayOf(0xff.toByte(),0xfe.toByte())+original.toByteArray(Charsets.UTF_16LE)
    protected val before get()=StudioSrtImport.parseProject(raw)
    protected val edited get()=before.mapIndexed { i,c -> if (i==0) c.copy(text="静かな午後。") else c }
    protected val english get()=StudioEnglishTrack(studioCueFingerprint(before),"QA text only",2,
        before.mapIndexed { i,c -> c.copy(text=if(i==0) "Afternoon." else "Morning.") })
    protected val store get()=StudioStore(app)
    protected val vm get()=app.studio
    protected fun assertRestored(id:String) {
        assertArrayEquals(raw,store.rawJapaneseSrt(id)?.readBytes())
        assertEquals(edited,store.loadCues(id))
        assertEquals(english,store.loadEnglish(id))
        assertFalse(store.loadEnglish(id)!!.matches(edited))
        val p=store.projects().single { it.id==id }
        assertEquals(title,p.title); assertEquals(StudioMode.SUBTITLE_ONLY,p.mode)
        assertEquals("",p.uri); assertEquals(-1,p.track)
    }
    /** Only suggests the start directory. Android's real DocumentsUI owns and returns both grants. */
    protected fun realPickers(block:()->Unit) {
        val monitor=object: Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action==Intent.ACTION_OPEN_DOCUMENT || intent.action==Intent.ACTION_OPEN_DOCUMENT_TREE)
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,folderUri)
                return null
            }
        }
        inst.addMonitor(monitor)
        try { block() } finally { inst.removeMonitor(monitor) }
    }
    protected fun find(node:AccessibilityNodeInfo?, matches:(String)->Boolean):AccessibilityNodeInfo? {
        if(node==null) return null
        if(node.isEnabled && node.isVisibleToUser && matches(node.text?.toString()?.trim().orEmpty())) return node
        for(i in 0 until node.childCount) find(node.getChild(i),matches)?.let { return it }
        return null
    }
    protected fun tapPicker(matches:(String)->Boolean) {
        val end=SystemClock.elapsedRealtime()+25_000
        while(SystemClock.elapsedRealtime()<end) {
            var node=find(inst.uiAutomation.rootInActiveWindow,matches)
            while(node!=null) {
                if(node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                node=node.parent
            }
            SystemClock.sleep(120)
        }
        fail("Android Files did not present the expected action.")
    }

}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class StudioProjectArchiveJourneyTest : ArchiveQaFixture() {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun exportScreenCanRestoreIntoAnEmptyInstall() {
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Export").performClick()
            ui.onNodeWithText("Restore project backup").assertIsEnabled()
            ui.onNodeWithText("Save project backup").assertIsNotEnabled()
        }
    }
    @Test fun saveThroughRealFolderPickerBeforeUninstall() {
        val disk=store
        val p=StudioProject("qa-morning-source","","Morning QA.srt",-1,StudioMode.SUBTITLE_ONLY,"qa-private",1L)
        disk.storeSubtitleImport(p,before,raw); disk.saveCues(p.id,edited,true); disk.saveEnglish(p.id,english)
        ActivityScenario.launch(MainActivity::class.java).use {
            inst.runOnMainSync { vm.open(p) }
            ui.waitUntil(15_000){vm.state.value.active?.id==p.id && !vm.state.value.running}
            ui.onNodeWithText("Export").performClick()
            realPickers {
                ui.onNodeWithText("Save project backup").performClick()
                tapPicker { s -> s.equals("Use this folder",true) }
                tapPicker { s -> s.equals("Allow",true) }
                ui.waitUntil(20_000){ vm.state.value.info?.startsWith("Project backup verified:")==true || vm.state.value.error!=null }
            }
            assertNull(vm.state.value.error,vm.state.value.error)
            assertTrue(vm.state.value.info?.endsWith(".ssproject")==true)
            assertRestored(p.id)
        }
        File(app.filesDir,"before-archive-clean-install").writeText("neutral QA fixture")
    }
    @Test fun restoreTwiceThroughRealFilePickerAfterReinstall() {
        assertFalse(File(app.filesDir,"before-archive-clean-install").exists())
        assertTrue("Starting clean after uninstall",store.projects().isEmpty())
        ActivityScenario.launch(MainActivity::class.java).use {
            ui.onNodeWithText("Export").performClick()
            val ids=mutableSetOf<String>()
            realPickers {
                repeat(2) {
                    val known=ids.toSet()
                    ui.onNodeWithText("Restore project backup").performClick()
                    tapPicker { s -> s.endsWith(".ssproject") || s.startsWith("Morning QA-") }
                    ui.waitUntil(20_000){
                        val state=vm.state.value
                        state.error!=null || (!state.running && state.active?.id?.let { it !in known } == true)
                    }
                    assertNull(vm.state.value.error,vm.state.value.error)
                    val active=requireNotNull(vm.state.value.active); assertTrue(ids.add(active.id))
                    assertEquals(edited,vm.state.value.cues); assertTrue(vm.state.value.englishStale); assertFalse(vm.state.value.hasAudio)
                    ids.forEach(::assertRestored)
                }
            }
            assertEquals(2,store.projects().size)
            // A rejected document leaves both projects and the open selection untouched.
            val bad=File(app.cacheDir,"incomplete.ssproject").apply { writeBytes(byteArrayOf(0x53,0x53,0x50,0x41)) }
            val old=vm.state.value.active?.id
            inst.runOnMainSync { vm.restoreSubtitleProject(Uri.fromFile(bad)) }
            ui.waitUntil(15_000){ vm.state.value.error!=null && !vm.state.value.running }
            assertEquals(old, vm.state.value.active?.id); assertEquals(2, store.projects().size)
            ids.forEach(::assertRestored)
        }
    }

    @Test fun cancellationDuringPrivateStagingKeepsAllPreviouslyVisibleProjects() {
        val disk=store
        val keep=StudioProject("qa-keep-existing","","Keep.srt",-1,StudioMode.SUBTITLE_ONLY,"old",1L)
        disk.storeSubtitleImport(keep,before,raw)
        val first=disk.projects().map { it.id }.toSet()
        val payload=PortableSubtitleProject(title,edited,raw,english)
        var checks=0
        val stop=runCatching { disk.restorePortable(payload) {
            if(++checks==3) throw java.util.concurrent.CancellationException("QA stopped during staging")
        } }.exceptionOrNull()
        assertTrue(stop is java.util.concurrent.CancellationException)
        assertEquals(first,disk.projects().map { it.id }.toSet())
        assertEquals(before,disk.loadCues(keep.id)); assertArrayEquals(raw,disk.rawJapaneseSrt(keep.id)?.readBytes())
        val broken=File(app.filesDir,"studio/projects/"+keep.id+".raw-ja.srt")
        broken.writeBytes(byteArrayOf())
        assertNotNull(runCatching { disk.portableSnapshot(keep,before) }.exceptionOrNull())
    }
}

/** Independent user-clock check: no Compose test rule, virtual frame clock, or direct view-model actions. */
@RunWith(AndroidJUnit4::class)
class SystemClockProjectArchiveJourneyTest : ArchiveQaFixture() {
    @Test fun applicationRestoresWithSystemClockAndOrdinaryAccessibilityClicks() {
        val existing=store.projects()
        ActivityScenario.launch(MainActivity::class.java).use {
            tapPicker { it.equals("Export",true) }
            realPickers {
                tapPicker { it=="Restore project backup" }
                tapPicker { it.endsWith(".ssproject") || it.startsWith("Morning QA-") }
                val deadline=SystemClock.elapsedRealtime()+20_000
                while(SystemClock.elapsedRealtime()<deadline) {
                    val state=vm.state.value
                    if(!state.running && (state.error!=null || state.active?.id?.let { id -> existing.none { it.id==id } }==true)) break
                    SystemClock.sleep(60)
                }
                inst.waitForIdleSync()
                val state=vm.state.value
                assertNull(state.error,state.error)
                val active=requireNotNull(state.active) { "System clock restore did not open the project" }
                assertTrue(existing.none { it.id==active.id }); assertRestored(active.id)
                assertEquals(existing.map { it.id }.toSet()+active.id,store.projects().map { it.id }.toSet())
            }
        }
    }
}
