package com.studiosubtitle

import android.content.Intent
import android.provider.DocumentsContract
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Drive Android's real document picker; CI uninstalls the app between the two methods. */
@RunWith(AndroidJUnit4::class)
class RealModelBackupFolderTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val app = inst.targetContext
    private val origin = "com.android.externalstorage.documents"
    private val docId = "primary:Documents/StudioVerifiedBackupQa"
    private val tree = DocumentsContract.buildTreeDocumentUri(origin,docId)
    private val bytes = ByteArray(7877) { (it * 37 + 11).toByte() }
    private val model = StudioModels.Model("qa-public-model.bin","about:blank",bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
    private val store get() = StudioStore(app)
    private val source get() = File(store.models,model.name)

    private fun findNode(node: AccessibilityNodeInfo?, match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null) return null
        if (match(node)) return node
        for (i in 0 until node.childCount) findNode(node.getChild(i),match)?.let { return it }
        return null
    }
    private fun tap(label: String, belongsToDocumentsUi: Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 25_000
        while (SystemClock.elapsedRealtime() < deadline) {
            var hit = findNode(inst.uiAutomation.rootInActiveWindow) {
                it.isEnabled && it.isVisibleToUser && it.text?.toString()?.trim()?.equals(label,ignoreCase = true) == true &&
                    (!belongsToDocumentsUi || it.packageName?.toString()?.endsWith("documentsui") == true)
            }
            while (hit != null) {
                if (hit.isClickable && hit.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                hit = hit.parent
            }
            SystemClock.sleep(150)
        }
        fail("No enabled picker action named $label")
    }

    private fun withPickedFolder(block: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { activity ->
            activity.onActivity {
                @Suppress("DEPRECATION")
                it.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                    putExtra(DocumentsContract.EXTRA_INITIAL_URI,DocumentsContract.buildDocumentUri(origin,docId))
                },2401)
            }
            tap("Use this folder",true)
            tap("Allow",false)
            val deadline = SystemClock.elapsedRealtime() + 8000
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            var failure: Throwable? = null
            do {
                failure = runCatching { app.contentResolver.takePersistableUriPermission(tree,flags) }.exceptionOrNull()
                if (failure == null) break
                SystemClock.sleep(100)
            } while (SystemClock.elapsedRealtime() < deadline)
            assertNull("Android must grant the user-selected folder URI",failure)
            block()
        }
    }

    @Test fun selectRealDocumentsFolderAndExportBeforeUninstall() = withPickedFolder {
        source.writeBytes(bytes)
        val copy = StudioModelBackup(app,store,listOf(model)).saveToFolder(model.name,tree,{}, { _,_ -> })
        assertEquals(model.name,copy)
        assertArrayEquals(bytes,source.readBytes())
        File(app.filesDir,"qa-before-uninstall").writeText("test fixture")
    }

    @Test fun selectRealDocumentsFolderAndRestoreAfterCleanReinstall() = withPickedFolder {
        assertFalse("app-private marker survived uninstall",File(app.filesDir,"qa-before-uninstall").exists())
        assertFalse("app-specific model should have been removed by uninstall",source.exists())
        val output = DocumentsContract.buildDocumentUriUsingTree(tree, "$docId/${model.name}")
        assertEquals(model, StudioModelBackup(app,store,listOf(model)).restore(output,{}, { _,_ -> }))
        assertArrayEquals(bytes,source.readBytes())
        assertFalse(store.models.list().orEmpty().any { it.startsWith(".studio-model-restore-") })
    }
}
