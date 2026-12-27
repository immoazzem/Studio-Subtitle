package com.studiosubtitle

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Ordinary project UI and real Android Files on a fresh, empty emulator. No model or decoder.
 * Each case starts a new process and writes exactly one file. The OS's new grant, NOT a guessed
 * filename or a test-supplied result, is used for readback with the application's own resolver. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SavedTrackExportPickerTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val disk get() = StudioStore(app)
    private val vm get() = app.studio
    private val tag = "StudioExportQA"
    private val stem = "Quiet.Film.日本語"
    private val id = "neutral-export-picker"
    private val authority = "com.android.externalstorage.documents"
    private val docPackages = setOf("com.android.documentsui","com.google.android.documentsui")
    private val ja = listOf(Cue(2100,3417,"窓を開けます。","007"), Cue(140,750,"静かな朝。","0002"))
    private val en = listOf(Cue(2100,3417,"I open the window.","007"), Cue(140,750,"A quiet morning.","0002"))
    private val firstPass = listOf(Cue(90,610,"朝です。"), Cue(2000,2460,"窓。"))
    private val jaBytes = "007\n00:00:02,100 --> 00:00:03,417\n窓を開けます。\n\n0002\n00:00:00,140 --> 00:00:00,750\n静かな朝。\n".toByteArray()
    private val enBytes = "007\n00:00:02,100 --> 00:00:03,417\nI open the window.\n\n0002\n00:00:00,140 --> 00:00:00,750\nA quiet morning.\n".toByteArray()
    private val rawBytes = "1\n00:00:00,090 --> 00:00:00,610\n朝です。\n\n2\n00:00:02,000 --> 00:00:02,460\n窓。\n".toByteArray()
    private fun hash(bytes:ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private fun seedIfEmpty() {
        if(disk.projects().isEmpty()) {
            // The export workspace uses the same controls for saved audio and video. No input
            // sound/video is required for existing captions; do not run recognition as a shortcut.
            val p=StudioProject(id,Uri.fromFile(File(app.cacheDir,"missing-neutral.wav")).toString(),
                stem+".wav",0,StudioMode.AUDIO,"neutral-captions-only",1L)
            disk.saveRawJapanese(id,firstPass);disk.saveCues(id,ja,true)
            disk.saveEnglish(id,StudioEnglishTrack(studioCueFingerprint(ja),"neutral fixture",0,en))
            disk.save(p,verify=true)
        }
        assertEquals(id,disk.projects().single().id)
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
        unchanged()
    }
    private fun unchanged() {
        assertEquals(ja,disk.loadCues(id));assertEquals(en,disk.loadEnglish(id)?.cues)
        assertArrayEquals(rawBytes,requireNotNull(disk.rawJapaneseSrt(id)).readBytes())
    }
    private fun shell(cmd:String):String =
        ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }
    private fun focus() = shell("dumpsys window").lineSequence().filter { "mCurrentFocus=" in it }.joinToString(";"){it.trim()}
    private fun resumed() = shell("dumpsys activity activities").lineSequence()
        .filter { "topResumedActivity=" in it || "mResumedActivity:" in it || "ResumedActivity:" in it }
        .take(5).joinToString(";"){it.trim()}
    private fun grants():Set<Uri> {
        val dump=shell("dumpsys activity -p com.studiosubtitle permissions")
        // The package filter limits the UID; inspect only individual external-storage documents
        // actually granted by the OS. Ignore unrelated components and tree grants.
        return Regex("""content://com\.android\.externalstorage\.documents/document/[^\s}\]]+""")
            .findAll(dump).map { Uri.parse(it.value) }.toSet()
    }
    private fun nodes(root:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> {
        if(root==null) return emptyList()
        val seen=ArrayList<AccessibilityNodeInfo>()
        fun visit(n:AccessibilityNodeInfo) {
            if(seen.size>=400) return
            seen.add(n)
            for(i in 0 until n.childCount) n.getChild(i)?.let { visit(it) }
        }
        visit(root)
        return seen
    }
    private fun description(n:AccessibilityNodeInfo):String {
        val b=Rect();n.getBoundsInScreen(b)
        return "pkg="+n.packageName+" id="+n.viewIdResourceName+" text="+n.text+" desc="+n.contentDescription+
            " class="+n.className+" enabled="+n.isEnabled+" visible="+n.isVisibleToUser+" click="+n.isClickable+" bounds="+b.toShortString()
    }
    private fun compactWindow():String {
        val a=ins.uiAutomation
        return "focus="+focus()+" resumed="+resumed()+" activeRoot="+a.rootInActiveWindow?.packageName+
            " windows="+a.windows.joinToString(";"){w->"type="+w.type+" active="+w.isActive+" focused="+w.isFocused+" owner="+w.root?.packageName}
    }
    private fun labeled(n:AccessibilityNodeInfo) = listOf(n.text,n.contentDescription).any { it?.toString()?.trim().equals("Save",true) }
    private fun ownerPackage(node:AccessibilityNodeInfo?)=node?.packageName?.toString()
    private fun clickTarget(label:AccessibilityNodeInfo,pkg:String):AccessibilityNodeInfo? {
        var n:AccessibilityNodeInfo?=label
        while(n!=null && ownerPackage(n)==pkg) {
            if(n.isEnabled && n.isVisibleToUser && n.isClickable) return n
            n=n.parent
        }
        return null
    }
    private fun clickRealPickerOnce() {
        val a=ins.uiAutomation
        val end=SystemClock.elapsedRealtime()+20_000
        while(SystemClock.elapsedRealtime()<end) {
            val active=a.rootInActiveWindow
            val roots=(listOfNotNull(active)+a.windows.filter { it.type==AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { it.root })
            for(root in roots) {
                val pkg=ownerPackage(root) ?: continue
                if(pkg !in docPackages) continue
                val tree=nodes(root)
                val targets=tree.filter { ownerPackage(it)==pkg && it.isEnabled && it.isVisibleToUser && labeled(it) }
                    .mapNotNull {label->clickTarget(label,pkg)?.let { target->label to target }}
                    .distinctBy { (_,target)->Rect().also {target.getBoundsInScreen(it)} }
                if(targets.isEmpty()) continue
                val focused=focus();val top=resumed()
                if(!focused.contains(pkg+"/") || !top.contains(pkg+"/")) continue
                assertEquals("Ambiguous Files Save targets; no input sent",1,targets.size)
                val (label,target)=targets.single()
                val legacy=ownerPackage(active) in docPackages && nodes(active).any { n->
                    n.isVisibleToUser && n.isEnabled && n.text?.toString()?.trim().equals("Save",true) && clickTarget(n,pkg)!=null }
                Log.i(tag,"Files owner="+focused+" resumed="+top+" activeRoot="+ownerPackage(active)+" legacyTextRootMatch="+legacy)
                Log.i(tag,"Visible Save label: "+description(label)+"; action target: "+description(target))
                assertTrue("Files rejected the single labeled Save action",target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                return
            }
            SystemClock.sleep(140)
        }
        throw AssertionError("No unique labeled Save on the focused, resumed Android Files window")
    }
    private fun waitFor(label:String,test:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+20_000
        while(!test()) {
            if(SystemClock.elapsedRealtime()>=end) throw AssertionError("Timed out: "+label+
                " state: running="+vm.state.value.running+" info="+vm.state.value.info+" error="+vm.state.value.error)
            SystemClock.sleep(80)
        }
    }
    private fun save(button:String,suffix:String,message:String,expected:ByteArray,expectedRows:List<Cue>) {
        seedIfEmpty()
        val a=ins.uiAutomation; val oldFlags=a.serviceInfo.flags
        // Temporarily observe the instrumentation service's windows/IDs. No device setting,
        // application permission or storage grant is changed; Files owns the actual user grant.
        a.serviceInfo=a.serviceInfo.apply { flags=flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        val launches=ConcurrentLinkedQueue<Intent>()
        val name=stem+suffix
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action==Intent.ACTION_CREATE_DOCUMENT) {
                    launches.add(Intent(intent))
                    Log.i(tag,"Outgoing action="+intent.action+" type="+intent.type+" title="+intent.getStringExtra(Intent.EXTRA_TITLE)+
                        " resolved="+intent.resolveActivity(app.packageManager)?.flattenToShortString()+" categories="+intent.categories)
                    // Same neutral starting-folder hint as the prior failing journey. Do not
                    // synthesize a result, grant, destination URI, filename, or picker tap.
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri(authority,"primary:Download/StudioExportPickerQa"))
                }
                return null
            }
        }
        ins.addMonitor(monitor)
        try { ActivityScenario.launch(MainActivity::class.java).use {
            try {
                ui.waitUntil(20_000){vm.state.value.projects.any{p->p.id==id}}
                ui.onNodeWithContentDescription("Open latest project").assertIsEnabled().performClick()
                ui.waitUntil(20_000){vm.state.value.active?.id==id && !vm.state.value.running}
                assertEquals(ja,vm.state.value.cues);assertFalse(vm.state.value.englishStale)
                ui.onNode(hasText("Export") and SemanticsMatcher.expectValue(SemanticsProperties.Role,Role.Tab)).performClick()
                val before=grants()
                val control=ui.onNodeWithText(button).performScrollTo().assertIsDisplayed().assertIsEnabled()
                Log.i(tag,"Before "+button+" "+compactWindow()+" grantsBefore="+before.size)
                control.performClick()
                waitFor("actual outgoing CREATE_DOCUMENT after "+button){launches.isNotEmpty()}
                val intent=launches.single()
                assertEquals("application/x-subrip",intent.type);assertEquals(name,intent.getStringExtra(Intent.EXTRA_TITLE))
                clickRealPickerOnce()
                waitFor("completed real provider write"){!vm.state.value.running &&
                    (vm.state.value.info==message || vm.state.value.error!=null)}
                assertNull(vm.state.value.error,vm.state.value.error);assertEquals(message,vm.state.value.info)
                val after=grants()-before
                assertEquals("Expected exactly one new Android-returned document grant: "+after,1,after.size)
                val uri=after.single()
                val resolver=app.contentResolver
                val display=resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)!!.use {c->
                    assertTrue(c.moveToFirst());c.getString(0)}
                assertEquals(name,display)
                val bytes=requireNotNull(resolver.openInputStream(uri)).use {stream->stream.readBytes()}
                assertArrayEquals("Provider bytes for "+button,expected,bytes)
                val parsed=StudioSrtImport.parseProject(bytes)
                assertEquals("IDs, order, text and millisecond bounds",expectedRows,parsed)
                assertEquals(1,launches.size);unchanged()
                Log.i(tag,"READBACK "+button+" returnedGrant="+uri+" name="+display+" mime="+resolver.getType(uri)+
                    " bytes="+bytes.size+" sha256="+hash(bytes)+" orderedIdsAndMs="+parsed.map{c->c.sourceId+":"+c.startMs+".."+c.endMs}+
                    " exactExpected=true savedTracksUnchanged=true AndroidResult="+message+" "+compactWindow())
            } catch(t:Throwable) {
                // Collect while the picker or unexpected overlay is still present, before
                // ActivityScenario.close. The only documents or captions here are seeded fixtures.
                Log.e(tag,"FAIL stage="+button+" launches="+launches.map { v->v.action+":"+v.getStringExtra(Intent.EXTRA_TITLE) }+
                    " grants="+grants()+" "+compactWindow())
                val roots=listOfNotNull(a.rootInActiveWindow)+a.windows.mapNotNull { w->w.root }
                roots.distinctBy{it.windowId}.forEach {r->
                    nodes(r).filter {n-> n.text!=null || n.contentDescription!=null || n.isClickable}
                        .take(50).forEach{n->Log.i(tag,"Failure node: "+description(n))}
                }
                throw t
            }
        } } finally { ins.removeMonitor(monitor);a.serviceInfo=a.serviceInfo.apply{flags=oldFlags} }
    }
    @Test fun japanese()=save("Save Japanese SRT",".ja.srt","SRT exported.",jaBytes,ja)
    @Test fun english()=save("Save English SRT",".en.srt","English SRT saved.",enBytes,en)
    @Test fun raw()=save("Save Raw Japanese SRT",".raw.ja.srt","Raw Japanese SRT saved.",rawBytes,
        firstPass.mapIndexed{i,c->c.copy(sourceId=(i+1).toString())})
}
