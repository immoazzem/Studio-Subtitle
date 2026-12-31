package com.studiosubtitle

import android.app.Application
import android.os.Bundle
import android.os.Process
import android.system.Os
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.DataInputStream
import java.io.File

/** Disposable androidTest. Fixed synthetic basename, never reads a real model or caller-provided path. */
@RunWith(AndroidJUnit4::class)
class TinyChunkTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val args = InstrumentationRegistry.getArguments()
    private val app get() = ins.targetContext.applicationContext
    private val root get() = StudioStore(app).models.canonicalFile
    private val body get() = File(root, "qa-multichunk-synthetic.bin")
    private val size = 2*1024*1024 + 37
    private val chunk = 8192
    private fun id(f: File): String { val s=Os.stat(f.path); return "${s.st_dev}:${s.st_ino}:${s.st_size}" }
    private fun checkRoot() {
        assertEquals("com.studiosubtitle",Application.getProcessName())
        assertEquals(app.applicationInfo.uid,Process.myUid())
        assertEquals("/storage/emulated/0/Android/data/com.studiosubtitle/files/studio-models",root.path)
        assertEquals(body.absolutePath,body.canonicalPath)
    }
    private fun frame(kind:String): JSONObject = JSONObject().put("kind",kind).put("session",args.getString("session")!!)
    private fun send(j:JSONObject) { ins.sendStatus(2,Bundle().apply { putString("qa_frame",j.toString()) }) }
    @Test fun writeFixture() {
        checkRoot()
        assertTrue(root.list()!!.isEmpty())
        assertTrue(body.createNewFile())
        val seed=args.getString("seed")!!.toInt()
        require(seed in 1..250)
        body.outputStream().use { out ->
            var off=0
            while(off<size) {
                val bytes=ByteArray(minOf(chunk,size-off)) { index ->
                    val i=off+index
                    (seed+31*i+i/7+13*(i/8192)+i/65537).toByte()
                }
                out.write(bytes); off+=bytes.size
            }
            out.fd.sync()
        }
        assertEquals(listOf(body.name),root.list()!!.toList())
        send(frame("written").put("dir",id(root)).put("id",id(body)).put("uid",Process.myUid()).put("pid",Process.myPid()))
    }
    private fun stream(refuse:Boolean) {
        checkRoot()
        assertEquals(listOf(body.name),root.list()!!.toList())
        val actual=id(body)
        val dir=id(root)
        val expected=args.getString("id")!!
        require(Regex("[0-9]+:[0-9]+:[0-9]+").matches(expected))
        val script="""exec <"$1" || exit 40
opened=$(stat -Lc '%d:%i:%s' /proc/self/fd/0) || exit 41
echo "${'$'}opened" >&2
id -u >&2 || exit 42
[ "${'$'}opened" = "$2" ] || exit 43
exec cat"""
        val p=ProcessBuilder("/system/bin/sh","-c",script,"qa",body.path,expected).start()
        try {
            p.outputStream.close()
            p.errorStream.bufferedReader().use { err ->
                val opened=err.readLine()
                assertEquals(actual,opened)
                assertEquals(Process.myUid().toString(),err.readLine())
                DataInputStream(p.inputStream).use { input ->
                    if(!refuse) {
                        assertEquals(expected,opened)
                        send(frame("open").put("id",opened).put("dir",dir).put("uid",Process.myUid()).put("pid",Process.myPid()))
                        var off=0; var seq=0
                        while(off<size) {
                            val bytes=ByteArray(minOf(chunk,size-off)); input.readFully(bytes)
                            send(frame("chunk").put("id",opened).put("seq",seq).put("offset",off)
                                .put("data",Base64.encodeToString(bytes,Base64.NO_WRAP)))
                            seq++; off+=bytes.size
                        }
                    } else assertNotEquals(expected,opened)
                    assertEquals(-1,input.read())
                }
                assertEquals(if(refuse) 43 else 0,p.waitFor())
                assertNull(err.readLine())
            }
            assertFalse(p.isAlive)
            assertEquals(actual,id(body)); assertEquals(dir,id(root))
            assertEquals(listOf(body.name),root.list()!!.toList())
            send(frame(if(refuse) "refused" else "closed").put("id",actual).put("dir",dir).put("childExit",p.exitValue()))
        } finally { p.destroy() }
    }
    @Test fun rejectWrongIdentity() { stream(true) }
    @Test fun readFixture() { stream(false) }
}
