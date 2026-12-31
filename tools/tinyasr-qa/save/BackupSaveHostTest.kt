package com.studiosubtitle

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract as DC
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Locale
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

/** API 28 DocumentsContract + resolver; provider protocol and storage controlled by this test. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE)
class BackupSaveHostTest {
    private val size = 262161
    private val ja get() = StudioTinyAsrModels.japanese
    private val vad get() = StudioTinyAsrModels.vad
    private fun fixture(salt:Int) = ByteArray(size) { i -> ((17*i + (i ushr 8) + salt) and 255).toByte() }
    private fun hash(b:ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private val tree = DC.buildTreeDocumentUri("qa.synthetic.save","chosen")
    private fun uri(id:String) = DC.buildDocumentUriUsingTree(tree,id)
    private lateinit var app:Application
    private lateinit var store:StudioStore
    private lateinit var backup:StudioModelBackup
    private lateinit var root:File
    private val names = linkedMapOf<String,String>()
    private val created = mutableListOf<String>()
    private val removed = mutableListOf<Pair<String,Long>>()
    private val renamed = mutableListOf<Pair<String,String>>()
    private val closed = mutableListOf<String>()
    private val read = mutableListOf<String>()
    private var rejectRename = false
    private var failWrite = false
    private var listCount = 0
    private val sentinel = "another app's unfinished work".toByteArray()
    private fun file(id:String) = File(root,id)
    private fun install(name:String) = File(store.models,name)
    private fun preexisting(id:String,name:String,body:ByteArray) { names[id]=name; file(id).writeBytes(body) }
    @Before fun setup() {
        app=RuntimeEnvironment.getApplication()
        store=StudioStore(app); backup=StudioModelBackup(app,store)
        root=Files.createTempDirectory(app.cacheDir.toPath(),"backup-provider-").toFile()
        for(m in listOf(ja,vad)) {
            for(d in listOf(store.models,store.legacyModels)) {
                val f=File(d,m.name); check(!f.exists() || f.delete())
            }
        }
        preexisting("foreign","studio-model-foreign.partial",sentinel)
        ShadowStatFs.registerStats(store.models,16384,16384,16384)
        ShadowContentResolver.registerProviderInternal("qa.synthetic.save",object:ContentProvider(){
            override fun onCreate()=true
            override fun getType(u:Uri)="application/octet-stream"
            override fun insert(u:Uri,v:ContentValues?):Uri?=error("not a document call")
            override fun update(u:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("not a document call")
            override fun delete(u:Uri,s:String?,a:Array<out String>?):Int=error("not a document call")
            override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):Cursor {
                val cols=requireNotNull(p)
                val c=MatrixCursor(cols)
                val ids = if(u==DC.buildChildDocumentsUriUsingTree(tree,"chosen")){
                    listCount++;names.keys.toList()
                }else listOf(DC.getDocumentId(u))
                for(id in ids) {
                    val row=c.newRow()
                    for(col in cols) row.add(when(col) {
                        OpenableColumns.DISPLAY_NAME -> names.getValue(id)
                        OpenableColumns.SIZE -> file(id).length()
                        else -> error("unexpected column: "+col)
                    })
                }
                return c
            }
            override fun call(method:String,arg:String?,extras:Bundle?):Bundle {
                val e=requireNotNull(extras)
                val u=requireNotNull(e.getParcelable<Uri>("uri"))
                val id=DC.getDocumentId(u)
                val out=Bundle()
                when(method){
                    "android:createDocument" -> {
                        check(id=="chosen")
                        check(e.getString(DC.Document.COLUMN_MIME_TYPE)=="application/octet-stream")
                        val name=requireNotNull(e.getString(DC.Document.COLUMN_DISPLAY_NAME))
                        check(name.startsWith("studio-model-") && name.endsWith(".partial"))
                        val child="owned-"+created.size; check(file(child).createNewFile());names[child]=name;created+=child
                        val doc=uri(child)
                        shadowOf(app.contentResolver).registerOutputStreamSupplier(doc) {
                            val output=file(child).outputStream()
                            object:OutputStream(){
                                override fun write(b:Int)=write(byteArrayOf(b.toByte()),0,1)
                                override fun write(b:ByteArray,off:Int,len:Int){
                                    if(failWrite){output.write(b,off,minOf(123,len));throw IOException("simulated partial provider write")}
                                    output.write(b,off,len)
                                }
                                override fun close(){output.close();closed+=child}
                            }
                        }
                        out.putParcelable("uri",doc)
                    }
                    "android:renameDocument" -> {
                        check(id in created && id in closed)
                        if(rejectRename) throw UnsupportedOperationException("provider cannot rename")
                        val name=requireNotNull(e.getString(DC.Document.COLUMN_DISPLAY_NAME))
                        check(names.values.none { it.equals(name,true) })
                        val newId="final-"+id
                        check(file(id).renameTo(file(newId)))
                        names.remove(id);names[newId]=name;renamed+=id to newId
                        val doc=uri(newId)
                        shadowOf(app.contentResolver).registerInputStreamSupplier(doc) {read+=newId;file(newId).inputStream()}
                        out.putParcelable("uri",doc)
                    }
                    "android:deleteDocument" -> {
                        check(id in created && names.getValue(id).endsWith(".partial"))
                        removed+=id to file(id).length();check(file(id).delete());names.remove(id)
                    }
                    else -> error("unexpected method: "+method)
                }
                return out
            }
        })
    }
    private fun save(key:String,check:()->Unit={},progress:(Long,Long)->Unit={_,_->})=
        backup.saveToFolder(key,tree,check,progress)
    private fun foreignIntact(){
        assertEquals("studio-model-foreign.partial",names["foreign"])
        assertArrayEquals(sentinel,file("foreign").readBytes())
    }
    private fun assertFailedOwned(length:Long){
        assertEquals(listOf("owned-0"),created);assertEquals(created,closed)
        assertEquals(listOf("owned-0" to length),removed);assertTrue(renamed.isEmpty())
        assertEquals(setOf("foreign"),names.keys);assertFalse(file("owned-0").exists());foreignIntact()
    }
    @Test fun saveTwoModelsThenReadProviderIndependentlyAndRestoreBoth(){
        val pins=listOf(ja to fixture(11),vad to fixture(79))
        for((m,b) in pins) install(m.name).writeBytes(b)
        assertEquals(setOf(ja.name,vad.name),backup.installed().map { it.fileName }.toSet())
        for((i,pair) in pins.withIndex()){
            val (m,original)=pair
            val seen=mutableListOf<Long>()
            assertEquals(m.name,save(m.name,progress={n,total->assertEquals(size.toLong(),total);seen+=n}))
            assertEquals(0L,seen.first());assertEquals(size.toLong(),seen.last());assertTrue(seen.any { it in 1L until size.toLong() })
            assertTrue(seen.zipWithNext().all { (a,b)->a<=b }); assertEquals(i+1,renamed.size)
            val bytes=file(renamed.last().second).readBytes()
            assertArrayEquals(original,bytes);assertEquals(m.sha,hash(bytes))
        }
        assertTrue(read.isEmpty());assertEquals(2,listCount)
        pins.forEach { (m,_)->check(install(m.name).delete()) }
        assertTrue(backup.installed().isEmpty())
        for((i,pair) in pins.withIndex()){
            val (m,original)=pair
            assertEquals(m,backup.restore(uri(renamed[i].second),{}){_,_->})
            assertArrayEquals(original,install(m.name).readBytes());assertEquals(m.sha,hash(install(m.name).readBytes()))
        }
        assertEquals(renamed.map{it.second},read);assertEquals(created,closed)
        assertTrue(removed.isEmpty());foreignIntact()
    }
    @Test fun existingCaseFoldedBackupIsNotOverwritten(){
        val b=fixture(11);install(ja.name).writeBytes(b)
        preexisting("prior",ja.name.uppercase(Locale.ROOT),sentinel)
        val name=save(ja.name)
        assertNotEquals(ja.name.lowercase(Locale.ROOT),name.lowercase(Locale.ROOT))
        assertTrue(name.startsWith(ja.name.substringBeforeLast('.')+"-"))
        assertTrue(name.endsWith("-1."+ja.name.substringAfterLast('.')))
        assertArrayEquals(sentinel,file("prior").readBytes());assertEquals(ja.name.uppercase(Locale.ROOT),names["prior"])
        val id=renamed.single().second;assertEquals(name,names[id]);assertArrayEquals(b,file(id).readBytes())
        assertTrue(removed.isEmpty());foreignIntact()
    }
    @Test fun closedPartialWriteFailureDeletesOnlyOwnedDocument(){
        val b=fixture(11);install(ja.name).writeBytes(b);failWrite=true
        val error=assertThrows(IOException::class.java){save(ja.name)}
        assertTrue(error.message.orEmpty().contains("partial provider write"))
        assertFailedOwned(123L);assertArrayEquals(b,install(ja.name).readBytes())
    }
    @Test fun cancellationAfterCompleteOutputClosePreventsPublication(){
        val b=fixture(79);install(vad.name).writeBytes(b)
        assertThrows(CancellationException::class.java){save(vad.name,check={if(closed.isNotEmpty())throw CancellationException("closed")})}
        assertFailedOwned(size.toLong());assertArrayEquals(b,install(vad.name).readBytes())
    }
    @Test fun staleInventoryAndSameLengthDamagedSourceDoNotPublish(){
        val b=fixture(11);val f=install(ja.name);f.writeBytes(b)
        val key=backup.installed().single().fileName
        check(f.delete())
        val missing=assertThrows(IllegalStateException::class.java){save(key)}
        assertTrue(missing.message.orEmpty().contains("not ready"));assertEquals(0,listCount);assertTrue(created.isEmpty())
        b[size/2]=(b[size/2].toInt() xor 1).toByte();f.writeBytes(b)
        val wrong=assertThrows(VerifiedModelCopy.VerificationFailure::class.java){save(key)}
        assertEquals(VerifiedModelCopy.Problem.DIGEST_MISMATCH,wrong.problem)
        assertFailedOwned(size.toLong());assertArrayEquals(b,f.readBytes())
    }
    @Test fun providerRefusingRenameLeavesNoPublishedOrOwnedPartial(){
        val b=fixture(79);install(vad.name).writeBytes(b);rejectRename=true
        val e=assertThrows(IllegalStateException::class.java){save(vad.name)}
        assertTrue(e.message.orEmpty().contains("cannot finish"));assertFailedOwned(size.toLong())
        assertArrayEquals(b,install(vad.name).readBytes())
    }
}
