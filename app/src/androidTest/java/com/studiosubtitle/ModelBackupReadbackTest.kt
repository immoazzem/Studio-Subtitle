package com.studiosubtitle

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic fixture, real Android resolver/document URIs/file descriptors. No real provider credentials or weights. */
@RunWith(AndroidJUnit4::class)
class ModelBackupReadbackTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val bytes = ByteArray(3073) { (it * 13 + 29).toByte() }
    private val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val model = StudioModels.Model("studio-qa-small-model.bin", "about:blank", bytes.size.toLong(), digest)
    private val root get() = File(app.noBackupFilesDir, "readback-qa-documents").apply { mkdirs() }
    private val store get() = StudioStore(app)
    private val source get() = File(store.models, model.name)
    private val folder get() = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "root")

    private fun reset() {
        root.listFiles().orEmpty().forEach { check(it.isFile && it.delete()) }
        check(source.parentFile!!.isDirectory || source.parentFile!!.mkdirs())
        source.writeBytes(bytes)
    }
    private fun client(provider: FixtureProvider): StudioModelBackup {
        provider.attachInfo(app, ProviderInfo().apply { authority = AUTHORITY })
        val transport = ContentResolver.wrap(provider)
        val local = object : ContextWrapper(app) { override fun getContentResolver(): ContentResolver = transport }
        return StudioModelBackup(local, store, listOf(model))
    }

    @Test fun rejectProviderThatSilentlyTruncatesOnPublishAndKeepPreviousBackup() {
        reset()
        val existing = File(root, model.name).apply { writeText("previous backup") }
        val p = FixtureProvider(root, "truncate")
        val failure = runCatching { client(p).saveToFolder(model.name, folder, {}, { _,_ -> }) }.exceptionOrNull()
        assertNotNull("mismatch in the provider's final document must not report success", failure)
        assertTrue("fixture must have reached the named published file", p.renamed)
        assertArrayEquals(bytes, source.readBytes())
        assertEquals("previous backup", existing.readText())
        assertEquals(listOf(model.name), root.list()!!.sorted())
    }

    @Test fun sameLengthWrongBytesAndDeniedReadAreNotSuccessfulBackups() {
        for (fault in listOf("changed", "unreadable")) {
            reset()
            val p = FixtureProvider(root, fault)
            assertNotNull("provider $fault", runCatching {
                client(p).saveToFolder(model.name, folder, {}, { _,_ -> })
            }.exceptionOrNull())
            assertTrue(p.renamed)
            assertArrayEquals(bytes, source.readBytes())
            assertEquals(emptyList<String>(), root.list()!!.sorted())
        }
    }

    @Test fun neverTouchExistingDocumentEvenIfProviderReturnsItsId() {
        reset()
        val existing = File(root,model.name).apply { writeText("unrelated existing file") }
        val p = FixtureProvider(root,"old-id")
        assertNotNull(runCatching { client(p).saveToFolder(model.name,folder,{}, { _,_ -> }) }.exceptionOrNull())
        assertTrue(p.renamed)
        assertEquals("unrelated existing file",existing.readText())
        assertArrayEquals(bytes,source.readBytes())
        assertEquals(listOf(model.name),root.list()!!.sorted())
    }

    @Test fun cancellationDuringReadbackPreservesExistingCopies() {
        reset()
        val old = File(root,model.name).apply { writeText("previous backup") }
        val p = FixtureProvider(root,"")
        val result = runCatching {
            client(p).saveToFolder(model.name,folder,{ if(p.finalReads > 0) throw CancellationException("stop") }, { _,_ -> })
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertArrayEquals(bytes,source.readBytes())
        assertEquals("previous backup",old.readText())
        assertEquals(listOf(model.name),root.list()!!.sorted())
    }

    @Test fun damagedRestoreNeverReplacesInstalledCopy() {
        reset()
        val damaged = File(root,model.name).apply { writeBytes(bytes.copyOf().also { it[1] = (it[1]+1).toByte() }) }
        val uri = DocumentsContract.buildDocumentUriUsingTree(folder,damaged.name)
        assertTrue(runCatching { client(FixtureProvider(root,"")).restore(uri,{}, { _,_ -> }) }.isFailure)
        assertArrayEquals(bytes,source.readBytes())
        assertTrue(damaged.isFile)
        assertFalse(store.models.list().orEmpty().any { it.startsWith(".studio-model-restore-") })
    }

    @Test fun createVerifiedBackupAndRemoveOnlySyntheticInstalledCopy() {
        reset()
        val previous = File(root, model.name).apply { writeText("existing file") }
        val p = FixtureProvider(root, "")
        val copied = client(p).saveToFolder(model.name, folder, {}, { _,_ -> })
        assertNotEquals(previous.name, copied)
        assertArrayEquals(bytes, File(root,copied).readBytes())
        assertTrue("must reopen the final provider URI, not the outgoing stream", p.finalReads > 0)
        assertEquals("existing file", previous.readText())
        check(source.delete()) // Stand in for losing the 3 KB fixture only; never delete real models.
        File(app.cacheDir, "readback-qa-relaunch").writeText("${android.os.Process.myPid()}\n$copied")
    }

    @Test fun freshProcessRestoresVerifiedExternalFixtureWithoutDownloading() {
        val receipt = File(app.cacheDir, "readback-qa-relaunch").readLines()
        if (InstrumentationRegistry.getArguments().getString("requireColdReopen") == "true") {
            assertNotEquals(receipt[0].toInt(), android.os.Process.myPid())
        }
        assertFalse(source.exists())
        val p = FixtureProvider(root, "")
        val relative = receipt[1]
        val chosen = DocumentsContract.buildDocumentUriUsingTree(folder,relative)
        assertEquals(model,client(p).restore(chosen, {}, { _,_ -> }))
        assertArrayEquals(bytes, source.readBytes())
        assertEquals("existing file",File(root, model.name).readText())
        assertFalse(root.list()!!.any { it.endsWith(".partial") })
        assertFalse(store.models.list().orEmpty().any { it.startsWith(".studio-model-restore-") })
    }

    // A small Android ContentProvider implementing SAF's document calls behind ContentResolver.wrap().
    // It is local to instrumentation, uses stable real files across processes, and is never in an APK manifest.
    private class FixtureProvider(private val store: File, private val fault: String) : ContentProvider() {
        var renamed = false
        var finalReads = 0
        private fun file(name: String) = File(store, name).also {
            require(name.isNotBlank() && it.canonicalFile.parentFile == store.canonicalFile)
        }
        private fun reply(uri: Uri) = Bundle().apply { putParcelable("uri", uri) }
        override fun onCreate() = true
        @Deprecated("Used by framework")
        override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
            @Suppress("DEPRECATION") val inUri = extras?.getParcelable<Uri>("uri") ?: return null
            return when (method) {
                "android:createDocument" -> {
                    val target = file(extras.getString(Document.COLUMN_DISPLAY_NAME)!!)
                    check(target.createNewFile())
                    reply(DocumentsContract.buildDocumentUriUsingTree(inUri,target.name))
                }
                "android:renameDocument" -> {
                    if (fault == "old-id") {
                        renamed = true
                        return reply(DocumentsContract.buildDocumentUriUsingTree(inUri,"studio-qa-small-model.bin"))
                    }
                    val src = file(DocumentsContract.getDocumentId(inUri))
                    val target = file(extras.getString(Document.COLUMN_DISPLAY_NAME)!!)
                    check(!target.exists() && src.renameTo(target))
                    renamed = true
                    when(fault) {
                        "truncate" -> target.writeBytes(target.readBytes().copyOf(target.length().toInt() - 1))
                        "changed" -> target.writeBytes(target.readBytes().also { it[0] = (it[0]+1).toByte() })
                    }
                    reply(DocumentsContract.buildDocumentUriUsingTree(inUri,target.name))
                }
                "android:deleteDocument" -> {
                    check(file(DocumentsContract.getDocumentId(inUri)).delete()); Bundle()
                }
                else -> super.call(method, arg, extras)
            }
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
            val cols = projection?.toList()?.toTypedArray() ?: arrayOf(Document.COLUMN_DOCUMENT_ID,OpenableColumns.DISPLAY_NAME)
            val files = if (uri.lastPathSegment == "children") store.listFiles().orEmpty().toList()
                else listOf(file(DocumentsContract.getDocumentId(uri)))
            return MatrixCursor(cols).apply { for (f in files.filter { it.isFile }) addRow(cols.map {
                when(it) {
                    Document.COLUMN_DOCUMENT_ID, OpenableColumns.DISPLAY_NAME -> f.name
                    OpenableColumns.SIZE -> f.length()
                    else -> null
                }
            }) }
        }
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val f = file(DocumentsContract.getDocumentId(uri))
            if (mode == "r" && !f.name.endsWith(".partial")) {
                finalReads++
                if (fault == "unreadable") throw java.io.FileNotFoundException("fixture read denied")
            }
            return ParcelFileDescriptor.open(f,ParcelFileDescriptor.parseMode(mode))
        }
        override fun getType(uri: Uri) = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
        override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
    }
    companion object { private const val AUTHORITY = "com.studiosubtitle.qa.backup-fixture" }
}
