package com.studiosubtitle

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Instrumentation
import android.content.ContentValues
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
    private val profile get() = InstrumentationRegistry.getArguments().getString("exportProfile") ?: "default"
    private val testedSha get() = requireNotNull(InstrumentationRegistry.getArguments().getString("testedSha"))
    private val stamp get() = "testedSha="+testedSha+" profile="+profile
    // Different neutral basename keeps the OS Files grants distinct across isolated profiles.
    private val stem get() = if (profile == "compact-large") "Quiet.Large.日本語" else "Quiet.Film.日本語"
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
                control.performTouchInput { click(center) }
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
                    " exactExpected=true savedTracksUnchanged=true AndroidResult="+message+" "+stamp+" "+compactWindow())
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

    // A required isolation of the old boundary. Only the two disposable catalog pins
    // differ from shipping; the VM, integrity worker, repair dialog and exporters are unmodified.
    private val filmId="post-refusal-saved-video"
    private val filmJa=listOf(Cue(140,750,"前の編集。","007"))
    private val filmEn=listOf(Cue(140,750,"Earlier edit.","007"))
    private val filmRaw="1\n00:00:00,090 --> 00:00:00,610\n朝です。\n".toByteArray()
    private val repairPreset=StudioPreset.ChronosAnimeWhisperSeg
    private fun film()=disk.projects().single { it.id==filmId && it.mode==StudioMode.VIDEO }
    private fun sourceBytes(uri:Uri)=requireNotNull(app.contentResolver.openInputStream(uri)).use { it.readBytes() }
    private fun receipt(p:StudioProject):String {
        val key=hash((p.fingerprint+":"+p.track+":"+StudioMode.EXTRACT.name).toByteArray())
        return requireNotNull(app.getSharedPreferences("extracted_audio_receipts",0).getString(key,null))
    }
    private fun filmSnapshot(p:StudioProject):String {
        val wav=disk.audioFile(p).readBytes()
        val public=sourceBytes(Uri.parse(receipt(p)))
        assertArrayEquals(wav,public);assertEquals(filmJa,disk.loadCues(p.id));assertEquals(filmEn,disk.loadEnglish(p.id)?.cues)
        assertArrayEquals(filmRaw,requireNotNull(disk.rawJapaneseSrt(p.id)).readBytes())
        val tracks=File(app.filesDir,"studio/projects").listFiles().orEmpty()
            .filter { it.name.startsWith(p.id+".") && !it.name.endsWith(".json") }.sortedBy{it.name}
        assertEquals(3,tracks.size)
        return (listOf(hash(sourceBytes(Uri.parse(p.uri))),hash(wav),receipt(p))+tracks.map{hash(it.readBytes())}).joinToString("|")
    }
    @Test fun seedSavedVideoBeforeColdReopen() {
        assertEquals("https://fixture.invalid/export-detector",repairPreset.detector.url)
        assertEquals("https://fixture.invalid/export-generator",repairPreset.model.url)
        assertTrue(disk.projects().isEmpty())
        val title=stem+".mp4"
        val resolver=app.contentResolver
        val uri=requireNotNull(resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,ContentValues().apply{
            put(MediaStore.MediaColumns.DISPLAY_NAME,title);put(MediaStore.MediaColumns.MIME_TYPE,"video/mp4")
            put(MediaStore.MediaColumns.RELATIVE_PATH,"Movies/Studio QA fixture/");put(MediaStore.MediaColumns.IS_PENDING,1)
        }))
        resolver.openOutputStream(uri)!!.use { out->ins.context.assets.open("silent-video.mp4").use { it.copyTo(out) } }
        assertEquals(1,resolver.update(uri,ContentValues().apply{put(MediaStore.MediaColumns.IS_PENDING,0)},null,null))
        val p=StudioProject(filmId,uri.toString(),title,StudioMedia.audioTracks(app,uri).single().index,StudioMode.VIDEO,disk.fingerprint(uri),1L)
        disk.saveRawJapanese(p.id,listOf(Cue(90,610,"朝です。")));disk.saveCues(p.id,filmJa,true)
        disk.saveEnglish(p.id,StudioEnglishTrack(studioCueFingerprint(filmJa),"qa",0,filmEn));disk.save(p,verify=true)
        // Read the precomputed matching silent WAV; no recognition or demux run is repeated.
        val wav=disk.audioFile(p)
        ins.context.assets.open("post-refusal-silence.wav").use {input->wav.outputStream().use {out->input.copyTo(out)}}
        assertTrue(StudioMedia.wavSampleCount(wav)>0)
        val key=hash((p.fingerprint+":"+p.track+":"+StudioMode.EXTRACT.name).toByteArray())
        assertEquals(stem+".wav",StudioAutomaticAudio(app).save(key,wav,p.title,{},{_ ->}).name)
        for((pin,body) in listOf(repairPreset.model to "neutral export generator fixture", repairPreset.detector to "neutral export detector fixture")) {
            val b=body.toByteArray();assertEquals(pin.sha,hash(b));assertEquals(pin.bytes,b.size.toLong())
            File(disk.models,pin.name).writeBytes(b)
        }
        assertTrue(app.getSharedPreferences("studio_engine",0).edit().putString("preset",repairPreset.name).commit())
        assertTrue(app.getSharedPreferences("studio_notice_choice",0).edit().putBoolean("asked",true).commit())
        File(app.cacheDir,"post-refusal-baseline").writeText(filmSnapshot(p))
        File(app.cacheDir,"post-refusal-pid").writeText(android.os.Process.myPid().toString())
        Log.i(tag,"Seeded neutral video + published/private WAV bytes="+wav.length()+" sha256="+hash(wav.readBytes())+
            "; original 007/140..750ms edited pair and distinct 90..610ms raw. No native work.")
    }
    /** Navigate from Export's normal starting position using touch, not ScrollTo, programmatic
     * offsets, a focus request, or semantics activation. Use the actual scrollable viewport;
     * its size changes while a multi-line refusal is occupying its own space. */
    private fun fingerScrollToJapanese(control: SemanticsNodeInteraction, label: String): String? {
        val viewport = ui.onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                hasAnyDescendant(hasText(label) and hasClickAction())
        )
        val pxPerDp = app.resources.displayMetrics.density
        var swipes = 0
        while (true) {
            val v = viewport.fetchSemanticsNode().boundsInRoot
            val node = control.fetchSemanticsNode()
            val visible = node.boundsInRoot
            val uncut = control.getUnclippedBoundsInRoot()
            val full = visible.width >= node.size.width - 1 && visible.height >= node.size.height - 1 &&
                node.size.width > 0 && node.size.height > 0
            if (full) break
            check(swipes < 24 && v.height >= 58f * pxPerDp) {
                "Ordinary finger scroll could not expose Japanese Save: swipes=$swipes viewport=$v visible=$visible layout=$uncut"
            }
            val delta = (uncut.top.value + uncut.bottom.value) * 0.5f * pxPerDp - v.center.y
            // Move a finger towards the center as necessary. The drag distance is bounded
            // by the viewport and includes the ordinary touch slop. No release fling or tap.
            val distance = (kotlin.math.abs(delta) + 10f * pxPerDp)
                .coerceAtMost(v.height * 0.66f).coerceAtLeast(22f * pxPerDp)
            val dy = if (delta >= 0f) distance else -distance
            Log.i(tag,"FINGER SCROLL "+stamp+" step="+(swipes+1)+" viewport="+v+" before="+visible+
                " layoutDp="+uncut+" measuredPx="+node.size+" dyPx="+dy)
            viewport.performTouchInput {
                val x = width * 0.72f
                val start = androidx.compose.ui.geometry.Offset(x, height * 0.5f + dy / 2f)
                val end = androidx.compose.ui.geometry.Offset(x, height * 0.5f - dy / 2f)
                down(start)
                for (i in 1..12) moveTo(start + (end - start) * (i / 12f), delayMillis = 36L)
                moveTo(end, delayMillis = 130L)
                up()
            }
            swipes++
        }
        val n = control.fetchSemanticsNode()
        val box = n.boundsInRoot
        val text = ui.onNodeWithText(label, useUnmergedTree = true).assertIsDisplayed()
        val tn = text.fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> check(get(layouts)) }
        val l = layouts.single()
        val textFull = l.lineCount > 0 && l.getLineEnd(l.lineCount - 1) == label.length &&
            !l.hasVisualOverflow && tn.boundsInRoot.width >= tn.size.width - 1 &&
            tn.boundsInRoot.height >= tn.size.height - 1
        // Measured visible control, not an assumption about Compose's optional hit slop.
        val fullTarget = box.width + 0.5f >= 48f * pxPerDp && box.height + 0.5f >= 48f * pxPerDp
        val report = "swipes="+swipes+" pxPerDp="+pxPerDp+" viewport="+viewport.fetchSemanticsNode().boundsInRoot+
            " control="+box+" visibleDp="+(box.width / pxPerDp)+"x"+(box.height / pxPerDp)+
            " labelBounds="+tn.boundsInRoot+" labelLines="+l.lineCount+" labelEnd="+l.getLineEnd(l.lineCount - 1)+
            "/"+label.length+" visualOverflow="+l.hasVisualOverflow+" fullLabel="+textFull+" visible48="+fullTarget
        Log.i(tag, "SCROLLED TARGET "+stamp+" "+report)
        return report.takeUnless { fullTarget && textFull }
    }

    @Test fun coldVideoExportsImmediatelyAfterDetectorRefusalAndDeclinedRepair() {
        val p=film();val prior=File(app.cacheDir,"post-refusal-baseline").readText()
        assertEquals(prior,filmSnapshot(p))
        assertNotEquals(File(app.cacheDir,"post-refusal-pid").readText(),android.os.Process.myPid().toString())
        val launches=ConcurrentLinkedQueue<Intent>()
        val monitor=object:Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult? {
                if(intent.action==Intent.ACTION_CREATE_DOCUMENT) {
                    launches.add(Intent(intent))
                    Log.i(tag,"After refusal outgoing action="+intent.action+" type="+intent.type+" title="+intent.getStringExtra(Intent.EXTRA_TITLE))
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                        DocumentsContract.buildDocumentUri(authority,"primary:Download/StudioCumulativeQa"))
                }
                return null
            }
        }
        val a=ins.uiAutomation;val oldFlags=a.serviceInfo.flags
        a.serviceInfo=a.serviceInfo.apply { flags=flags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        ins.addMonitor(monitor)
        var step="open saved video"
        val largeProfile = mutableStateOf(false)
        try { ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            if (profile == "compact-large") scenario.onActivity { activity ->
                // Test-only layout configuration on the genuine Activity, not a device-wide
                // setting. Same production App, ViewModel, Files contract and physical tap.
                activity.setContent {
                    val deviceDensity = LocalDensity.current
                    val density = if (largeProfile.value) Density(deviceDensity.density, 1.4f) else deviceDensity
                    val width = if (largeProfile.value) Modifier.widthIn(max = 320.dp) else Modifier
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                        Box(width.fillMaxSize().testTag("QA constrained app")) {
                            CompositionLocalProvider(LocalDensity provides density) { StudioApp(vm) }
                        }
                    }
                }
            }
            try {
                ui.waitUntil(20_000) {vm.state.value.projects.any{it.id==p.id} && vm.state.value.modelsReady}
                assertEquals(repairPreset,vm.state.value.preset)
                ui.onNodeWithContentDescription("Open latest project").performClick()
                ui.waitUntil(20_000){ vm.state.value.active?.id==p.id && !vm.state.value.running }
                assertEquals(stem+".wav",vm.state.value.savedExtractedWav)
                assertEquals(prior,filmSnapshot(p))
                val f=File(disk.models,repairPreset.detector.name)
                val sibling=File(disk.models,repairPreset.model.name)
                assertEquals(repairPreset.detector.sha,hash(f.readBytes()));assertEquals(repairPreset.model.sha,hash(sibling.readBytes()))
                val mtime=f.lastModified()
                val altered=f.readBytes().also {b->b[b.lastIndex]=(b.last().toInt() xor 1).toByte()}
                f.writeBytes(altered);assertTrue(f.setLastModified(mtime));assertEquals(mtime,f.lastModified());assertEquals(repairPreset.detector.bytes,f.length())
                step="ordinary transcribe-again refusal"
                ui.onNodeWithContentDescription("Project tools").performClick()
                ui.onNodeWithText("Transcribe again").performClick();ui.onNodeWithText("Run again").performClick()
                val error="WhisperSeg speech detector failed its installed-file integrity check. Your subtitles were kept. Repair the selected models or restore a verified model backup."
                waitFor(step){!vm.state.value.running && vm.state.value.error==error && !vm.state.value.modelsReady}
                // Read the grant baseline BEFORE the old tap sequence. Do not insert a system
                // dump or an idle delay between declining repair and tapping the Japanese button.
                var known=grants()
                Log.i(tag,"Real selected detector digest refused prior to ASR; name="+repairPreset.detector.name+
                    " sameBytes="+f.length()+" mtimeUnchanged="+(f.lastModified()==mtime)+" state="+vm.state.value.error)
                ui.onNodeWithContentDescription("Project tools").performClick()
                ui.onNodeWithText("Repair selected models").performClick();ui.onNodeWithText("Not now").performClick()
                assertFalse(vm.state.value.downloading);assertArrayEquals(altered,f.readBytes());assertEquals(repairPreset.model.sha,hash(sibling.readBytes()))
                assertEquals(prior,filmSnapshot(p))
                ui.onNodeWithText("Pipeline").performClick()
                if (profile == "compact-large") ui.runOnIdle { largeProfile.value = true }
                ui.onNodeWithText("Export").performClick()
                var firstTargetProblem: String? = null
                fun one(label:String,suffix:String,done:String,want:ByteArray,rows:List<Cue>) {
                    step=label+" initial app tap"
                    val count=launches.size
                    val control=ui.onNode(hasText(label) and hasClickAction()).assertIsEnabled()
                    if (count == 0) {
                        check(label == "Save Japanese SRT")
                        firstTargetProblem = fingerScrollToJapanese(control, label)
                        assertEquals("No file action during finger scrolling",0,launches.size)
                    } else control.performScrollTo()
                    control.assertIsDisplayed()
                    val rectangle=control.fetchSemanticsNode().boundsInRoot
                    if (count == 0) {
                        // Read the actual text and hit target *before* the one physical tap. No
                        // wait for notification expiry, dismissal, or fallback semantics clicks.
                        assertEquals(error, vm.state.value.error)
                        val notice=ui.onNodeWithText(error, useUnmergedTree=true).assertIsDisplayed()
                        val node=notice.fetchSemanticsNode()
                        val bounds=node.boundsInRoot
                        val layouts=mutableListOf<TextLayoutResult>()
                        notice.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { get -> assertTrue(get(layouts)) }
                        val layout=layouts.single()
                        assertFalse("Integrity notice text truncated", layout.hasVisualOverflow)
                        assertEquals(error.length, layout.getLineEnd(layout.lineCount-1))
                        assertTrue("Integrity notice clipped: "+bounds+" vs "+node.size,
                            bounds.height >= node.size.height-1 && bounds.width >= node.size.width-1)
                        val widthDp=if(profile=="compact-large") ui.onNodeWithTag("QA constrained app")
                            .getUnclippedBoundsInRoot().let { (it.right-it.left).value } else app.resources.configuration.screenWidthDp.toFloat()
                        if(profile=="compact-large") assertTrue("Unexpected app width "+widthDp,widthDp in 1f..321f)
                        Log.i(tag,"VISIBLE REFUSAL "+stamp+" widthDp="+widthDp+" fontScale="+
                            (if(profile=="compact-large") 1.4f else app.resources.configuration.fontScale)+
                            " notice="+bounds+" lines="+layout.lineCount+" control="+rectangle+
                            " disjoint="+!bounds.overlaps(rectangle)+" fullText=true")
                        assertFalse("Integrity notice overlays enabled Export action: "+bounds+" vs "+rectangle,
                            bounds.overlaps(rectangle))
                    }
                    Log.i(tag,"After refusal single physical center tap "+label+" bounds="+rectangle+" "+stamp)
                    control.performTouchInput { click(center) }
                    // Snapshot the outgoing count immediately; if the old timeout repeats, refuse
                    // to re-tap. Report the actual top/active windows before this Activity closes.
                    step=label+" outgoing CREATE_DOCUMENT"
                    waitFor(step){launches.size==count+1}
                    val intent=launches.last()
                    assertEquals("application/x-subrip",intent.type);assertEquals(stem+suffix,intent.getStringExtra(Intent.EXTRA_TITLE))
                    step=label+" Files owner/Save";clickRealPickerOnce()
                    step=label+" actual result and provider bytes"
                    waitFor(done){!vm.state.value.running && vm.state.value.info==done}
                    assertNull(vm.state.value.error,vm.state.value.error)
                    val current=grants();val added=current-known;assertEquals("New provider grant "+added,1,added.size)
                    val uri=added.single();val bytes=sourceBytes(uri)
                    val name=app.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)!!.use{c->assertTrue(c.moveToFirst());c.getString(0)}
                    assertEquals(stem+suffix,name);assertArrayEquals(want,bytes)
                    assertEquals(rows,StudioSrtImport.parseProject(bytes));assertEquals(prior,filmSnapshot(p));known=current
                    Log.i(tag,"AFTER-DAMAGE READBACK "+label+" uri="+uri+" bytes="+bytes.size+" sha256="+hash(bytes)+
                        " rows="+rows.map{c->c.sourceId+":"+c.startMs+".."+c.endMs}+" exact=true protected=true "+stamp+" "+compactWindow())
                }
                one("Save Japanese SRT",".ja.srt","SRT exported.","007\n00:00:00,140 --> 00:00:00,750\n前の編集。\n".toByteArray(),filmJa)
                one("Save English SRT",".en.srt","English SRT saved.","007\n00:00:00,140 --> 00:00:00,750\nEarlier edit.\n".toByteArray(),filmEn)
                one("Save Raw Japanese SRT",".raw.ja.srt","Raw Japanese SRT saved.",filmRaw,listOf(Cue(90,610,"朝です。","1")))
                assertEquals(3,launches.size);assertFalse(vm.state.value.downloading);assertArrayEquals(altered,f.readBytes())
                // Keep actual picker/readback evidence even when only label/visible size is deficient.
                assertNull("Fully visible 48dp Japanese action and untruncated label after ordinary scrolling",firstTargetProblem)
            } catch(t:Throwable) {
                Log.e(tag,"AFTER-DAMAGE FAIL at "+step+" observedIntents="+launches.map{v->v.action+":"+v.getStringExtra(Intent.EXTRA_TITLE)}+
                    " grants="+grants()+" info="+vm.state.value.info+" error="+vm.state.value.error+" "+compactWindow())
                (listOfNotNull(a.rootInActiveWindow)+a.windows.mapNotNull{w->w.root}).distinctBy{r->r.windowId}.forEach{r->
                    nodes(r).filter{n->n.text!=null || n.contentDescription!=null || n.isClickable}.take(55)
                        .forEach{n->Log.i(tag,"After failure node: "+description(n))}
                }
                throw t
            }
        } } finally { ins.removeMonitor(monitor);a.serviceInfo=a.serviceInfo.apply{flags=oldFlags} }
    }
}
