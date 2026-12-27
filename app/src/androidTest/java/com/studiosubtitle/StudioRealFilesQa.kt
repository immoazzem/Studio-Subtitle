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
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import org.junit.Assert.*

/** Observe a real CREATE_DOCUMENT and read the provider result with the app's own resolver.
 * Never return a synthetic result, use storage permissions, or tap an unidentified window. */
internal class StudioRealFilesQa(private val ins: Instrumentation) {
    private val tag = "StudioExportQA"
    private val docPackages = setOf("com.android.documentsui","com.google.android.documentsui")
    fun shell(cmd:String):String =
        ParcelFileDescriptor.AutoCloseInputStream(ins.uiAutomation.executeShellCommand(cmd)).bufferedReader().use { it.readText() }
    fun focus() = shell("dumpsys window").lineSequence().filter { "mCurrentFocus=" in it }.joinToString(";"){it.trim()}
    fun resumed() = shell("dumpsys activity activities").lineSequence()
        .filter { "topResumedActivity=" in it || "mResumedActivity:" in it || "ResumedActivity:" in it }
        .take(5).joinToString(";"){it.trim()}
    fun grants():Set<Uri> {
        val dump=shell("dumpsys activity -p com.studiosubtitle permissions")
        // The package filter limits the UID; inspect only individual external-storage documents
        // actually granted by the OS. Ignore unrelated components and tree grants.
        return Regex("""content://com\.android\.externalstorage\.documents/document/[^\s}\]]+""")
            .findAll(dump).map { Uri.parse(it.value) }.toSet()
    }
    fun nodes(root:AccessibilityNodeInfo?):List<AccessibilityNodeInfo> {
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
    fun description(n:AccessibilityNodeInfo):String {
        val b=Rect();n.getBoundsInScreen(b)
        return "pkg="+n.packageName+" id="+n.viewIdResourceName+" text="+n.text+" desc="+n.contentDescription+
            " class="+n.className+" enabled="+n.isEnabled+" visible="+n.isVisibleToUser+" click="+n.isClickable+" bounds="+b.toShortString()
    }
    fun compactWindow():String {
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
    fun clickRealPickerOnce() {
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

    fun read(uri: Uri): ByteArray = requireNotNull(ins.targetContext.contentResolver.openInputStream(uri)).use { it.readBytes() }

    fun readback(label: String, name: String, expected: ByteArray, expectedRows: List<Cue>,
                 tap: () -> Unit, awaitAppWrite: () -> Unit): Uri {
        val a=ins.uiAutomation
        val oldFlags=a.serviceInfo.flags
        val launches=ConcurrentLinkedQueue<Intent>()
        val monitor=object: Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action==Intent.ACTION_CREATE_DOCUMENT) {
                    launches.add(Intent(intent))
                    // Starting directory only, never a URI grant or picker result.
                    intent.putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents","primary:Download/StudioControlGate"))
                }
                return null
            }
        }
        a.serviceInfo=a.serviceInfo.apply { this.flags=oldFlags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
            AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS }
        ins.addMonitor(monitor)
        try {
            val before=grants()
            tap()
            val until=SystemClock.elapsedRealtime()+20_000
            while(launches.isEmpty() && SystemClock.elapsedRealtime()<until) SystemClock.sleep(50)
            assertEquals("Expected one real CreateDocument for "+label+"; "+compactWindow(),1,launches.size)
            val intent=launches.single()
            assertEquals("application/x-subrip",intent.type)
            assertEquals(name,intent.getStringExtra(Intent.EXTRA_TITLE))
            clickRealPickerOnce()
            awaitAppWrite()
            val added=grants()-before
            assertEquals("One new Android grant for "+label+": "+added,1,added.size)
            val uri=added.single()
            val resolver=ins.targetContext.contentResolver
            val display=requireNotNull(resolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)).use {
                assertTrue(it.moveToFirst());it.getString(0)
            }
            assertEquals(name,display)
            val actual=read(uri)
            assertArrayEquals("Exact provider bytes "+label,expected,actual)
            val rows=StudioSrtImport.parseProject(actual)
            assertEquals("Exact cue IDs, millisecond bounds, order and text",expectedRows,rows)
            assertEquals("Single app and provider round trip",1,launches.size)
            val digest=MessageDigest.getInstance("SHA-256").digest(actual).joinToString("") { "%02x".format(it) }
            Log.i(tag,"CONTROL-EXPORT READBACK "+label+" name="+display+" bytes="+actual.size+" sha256="+digest+
                " id-ms="+rows.map { it.sourceId+":"+it.startMs+".."+it.endMs }+" matched=true")
            return uri
        } catch(t:Throwable) {
            Log.e(tag,"CONTROL-EXPORT failure at "+label+" intents="+launches.size+" "+compactWindow(),t)
            throw t
        } finally {
            ins.removeMonitor(monitor);a.serviceInfo=a.serviceInfo.apply { this.flags=oldFlags }
        }
    }
}
