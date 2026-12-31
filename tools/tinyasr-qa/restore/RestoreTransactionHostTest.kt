package com.studiosubtitle

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowStatFs

/** Same-length artificial pins make the digest, not the size or display name, decide publication. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class RestoreTransactionHostTest {
    private val count = 262161
    private fun bytes(salt: Int) = ByteArray(count) { i -> ((i * 17 + (i ushr 8) + salt) and 255).toByte() }
    private val ja get() = StudioTinyAsrModels.japanese
    private val vad get() = StudioTinyAsrModels.vad
    private lateinit var store: StudioStore
    private lateinit var backup: StudioModelBackup
    private lateinit var app: Application
    private val uri = Uri.parse("content://qa.synthetic.restore/document/1")
    private var docName: String? = null
    private var docSize: Long? = null
    private var opens = 0
    private var closed = false
    private lateinit var keep: List<File>
    private lateinit var saved: List<Pair<Any, List<Byte>>>
    private fun snapshot(f: File) = Pair(requireNotNull(Files.readAttributes(f.toPath(),
        BasicFileAttributes::class.java).fileKey()), f.readBytes().toList())
    private fun preserved() {
        assertEquals(saved, keep.map(::snapshot))
        assertEquals(emptyList<String>(), store.models.list().orEmpty().filter { it.startsWith(".studio-model-restore-") && it.endsWith(".partial") })
    }
    private fun dest(name: String) = File(store.models,name)
    @Before fun setup() {
        app = RuntimeEnvironment.getApplication()
        store = StudioStore(app)
        backup = StudioModelBackup(app,store)
        // A sandbox may be shared across individual JUnit methods. Only remove our two test model paths.
        for (p in listOf(ja.name, vad.name)) {
            val f = dest(p)
            if (f.exists()) check(f.deleteRecursively())
        }
        check(store.legacyModels.isDirectory || store.legacyModels.mkdirs())
        val files = listOf(File(store.legacyModels,ja.name), File(store.legacyModels,vad.name),
            dest(StudioModels.vad.name), dest(StudioModels.whisperSeg.name), dest("unrelated.partial"))
        files.forEachIndexed { i,f -> f.writeText("preexisting sentinel " + i) }
        keep = files
        saved = files.map(::snapshot)
        ShadowStatFs.registerStats(store.models, 16384, 16384, 16384)
        ShadowContentResolver.registerProviderInternal("qa.synthetic.restore",object: ContentProvider(){
            override fun onCreate() = true
            override fun getType(uri: Uri) = "application/octet-stream"
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
                val cols = requireNotNull(projection)
                val cur = MatrixCursor(cols)
                val row = cur.newRow()
                for (col in cols) row.add(when(col){
                    OpenableColumns.DISPLAY_NAME -> docName
                    OpenableColumns.SIZE -> docSize
                    else -> error("unexpected column " + col)
                })
                return cur
            }
            override fun insert(uri: Uri, values: ContentValues?): Uri? = error("read only")
            override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = error("read only")
            override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = error("read only")
        })
        assertEquals(count.toLong(), ja.bytes)
        assertEquals(ja.bytes, vad.bytes)
        assertNotEquals(ja.sha, vad.sha)
    }
    private fun doc(name: String?, size: Long?, body: ByteArray) {
        docName = name; docSize = size; opens = 0; closed = false
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            opens++
            object: ByteArrayInputStream(body) { override fun close() { closed = true; super.close() } }
        }
    }
    private fun restore(checkCancel: () -> Unit = {}) = backup.restore(uri,checkCancel) { _,_ -> }
    @Test fun renamedEqualSizeFilesPublishByDigestAndAppearInInstalledList() {
        val old = dest(ja.name); old.writeText("old installed bytes")
        val key = snapshot(old).first
        doc("renamed-backup.gz",count.toLong(),bytes(11))
        assertEquals(ja, restore()); assertTrue(closed); assertEquals(1, opens)
        assertNotEquals(key,snapshot(old).first)
        assertArrayEquals(bytes(11),old.readBytes())
        doc(ja.name,count.toLong(),bytes(79))
        assertEquals(vad,restore()); assertArrayEquals(bytes(79),dest(vad.name).readBytes())
        assertArrayEquals(bytes(11),old.readBytes())
        assertEquals(setOf(ja.name,vad.name),backup.installed().map { it.fileName }.toSet())
        preserved()
    }
    @Test fun missingSizeRequiresCanonicalNameAndBindsDigestToThatName() {
        doc("renamed.gz",null,bytes(11))
        assertThrows(IllegalStateException::class.java){restore()}
        assertEquals(0,opens)
        doc(vad.name.uppercase(java.util.Locale.ROOT),null,bytes(11))
        val wrong = assertThrows(IllegalStateException::class.java){restore()}
        assertTrue(wrong.message.orEmpty().contains("failed model verification")); assertTrue(closed)
        assertFalse(dest(vad.name).exists()); assertFalse(dest(ja.name).exists())
        doc(vad.name.uppercase(java.util.Locale.ROOT),null,bytes(79))
        assertEquals(vad,restore()); assertArrayEquals(bytes(79),dest(vad.name).readBytes())
        preserved()
    }
    @Test fun rejectedTruncatedCorruptAndOverrunPreserveBothInstalledInodes() {
        val a=dest(ja.name); a.writeBytes(bytes(11)); val b=dest(vad.name); b.writeBytes(bytes(79))
        val pair=listOf(a,b).map(::snapshot)
        for ((i,body) in listOf(bytes(11).copyOf(count-1), bytes(11).also { it[count/2]=42 }, bytes(11)+1.toByte()).withIndex()) {
            doc("backup.gz",count.toLong(),body)
            if(i==2){
                val e=assertThrows(VerifiedModelCopy.VerificationFailure::class.java){restore()}
                assertEquals(VerifiedModelCopy.Problem.OVERRUN,e.problem)
            } else {
                val e=assertThrows(IllegalStateException::class.java){restore()}
                assertTrue(e.message.orEmpty().contains("failed model verification"))
            }
            assertTrue(closed); assertEquals(1,opens); assertEquals(pair,listOf(a,b).map(::snapshot))
            preserved()
        }
    }
    @Test fun cancellationAfterSourceCloseBeforePublishLeavesInstalledFileUntouched() {
        val a=dest(ja.name); a.writeText("old"); val before=snapshot(a)
        doc("copied.gz",count.toLong(),bytes(11))
        assertThrows(CancellationException::class.java) {
            restore { if(closed) throw CancellationException("post-copy cancellation") }
        }
        assertTrue(closed); assertEquals(1,opens); assertEquals(before,snapshot(a)); preserved()
    }
    @Test fun targetCollisionRefusesPublishAndCleansOnlyOwnStage() {
        val collision=dest(vad.name); check(collision.mkdir())
        val child=File(collision,"keep"); child.writeText("do not remove")
        val before=snapshot(child)
        doc(vad.name,null,bytes(79))
        val e=assertThrows(IllegalStateException::class.java){restore()}
        assertTrue(e.message.orEmpty().contains("Could not install")); assertTrue(closed)
        assertTrue(collision.isDirectory); assertEquals(before,snapshot(child)); preserved()
    }
    @Test fun lowSpaceRefusesBeforeOpenAndInterruptedCleanupIsScoped() {
        val old=dest(ja.name);old.writeText("still installed"); val before=snapshot(old)
        doc(ja.name,null,bytes(11))
        ShadowStatFs.registerStats(store.models,1024,1024,1024)
        val e=assertThrows(IllegalStateException::class.java){restore()}
        assertTrue(e.message.orEmpty().contains("Not enough space")); assertEquals(0,opens)
        val abandoned=dest(".studio-model-restore-witness.partial");abandoned.writeText("incomplete")
        val sibling=dest(".studio-model-restore-witness.finished");sibling.writeText("keep")
        val sk=snapshot(sibling)
        backup.cleanInterruptedRestore()
        assertFalse(abandoned.exists());assertEquals(sk,snapshot(sibling))
        assertEquals(before,snapshot(old));preserved()
    }
}
