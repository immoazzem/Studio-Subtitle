package com.studiosubtitle

import android.app.Application
import android.os.Bundle
import android.os.Process
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Disposable androidTest overlay, not included in the app tree. */
@RunWith(AndroidJUnit4::class)
class TinyOrdinaryReadbackTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext
    private val root get() = StudioStore(app).models.canonicalFile
    private val body get() = File(root, "qa-ordinary.bin")
    private val missing get() = File(root, "qa-no-such-file.bin")
    private fun id(f: File): String { val s=Os.stat(f.path); return "${s.st_dev}:${s.st_ino}:${s.st_size}" }
    private fun base(): JSONObject {
        assertEquals("com.studiosubtitle", Application.getProcessName())
        assertEquals(app.applicationInfo.uid, Process.myUid())
        assertEquals("/storage/emulated/0/Android/data/com.studiosubtitle/files/studio-models", root.path)
        return JSONObject().put("uid", Process.myUid()).put("pid", Process.myPid())
            .put("dir", root.path).put("dirId", id(root)).put("fileId", id(body))
    }
    private fun send(j: JSONObject) {
        ins.sendStatus(2, Bundle().apply { putString("qa_readback", j.toString()) })
    }
    @Test fun createOrdinaryFile() {
        assertTrue(body.createNewFile())
        val seed = InstrumentationRegistry.getArguments().getString("seed")!!.toInt()
        require(seed in 0..250)
        body.outputStream().use { out ->
            for (i in 0 until 3079) out.write((seed + 29*i + (i / 7)) and 255)
            out.fd.sync()
        }
        assertEquals(listOf(body.name),root.list()!!.sorted())
        val errno = try { Os.stat(missing.path); -1 } catch (e: ErrnoException) { e.errno }
        assertEquals(OsConstants.ENOENT,errno)
        send(base().put("negativeErrno",errno).put("name",body.name))
    }
    @Test fun readWithOrdinaryChild() {
        // Fresh instrumentation, no generator/seed in this method. The child
        // stats its opened stdin, then streams from that same inherited fd.
        // stderr (only a short stat record or a path error here) remains separate.
        val script = """exec <"$1" || exit 21; id -u >&2 || exit 22; stat -Lc '%d:%i:%s' /proc/self/fd/0 >&2 || exit 23; exec cat"""
        fun child(f: File): Triple<Int, ByteArray, String> {
            val p=ProcessBuilder("/system/bin/sh","-c",script,"qa",f.path).start()
            val bytes=p.inputStream.use { it.readBytes() }
            val err=p.errorStream.bufferedReader().use { it.readText() }.trim()
            return Triple(p.waitFor(), bytes, err)
        }
        val before=base()
        val (bad,empty,err)=child(missing)
        assertNotEquals(0,bad); assertEquals(0,empty.size); assertTrue(err.isNotEmpty())
        val (code,bytes,detail)=child(body)
        assertEquals(detail,0,code)
        assertEquals(listOf(Process.myUid().toString(),id(body)),detail.lines())
        assertEquals(before.getString("fileId"),id(body))
        assertEquals(listOf(body.name),root.list()!!.sorted())
        send(before.put("childUid",detail.lines()[0]).put("openedId",detail.lines()[1])
            .put("negativeExit",bad).put("negativeStderr",err.take(320))
            .put("body",Base64.encodeToString(bytes,Base64.NO_WRAP)))
    }
}
