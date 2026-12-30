package com.studiosubtitle

import android.content.Context
import android.os.Environment
import android.os.Process
import android.os.storage.StorageManager
import android.system.Os
import android.util.Log
import java.io.File
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.TimeUnit
import org.json.JSONObject

/** Instrumentation only. The observer executable is packaged immutable code, not a second
 * producer: it receives only the model directory, never the random challenge or its digest. */
internal object VolumeWitness {
    fun capture(app:Context,models:File,publish:(String,String)->Unit) {
        val parent=models.canonicalFile
        val ext=app.getExternalFilesDir(null)?.canonicalFile
        val files=app.filesDir.canonicalFile
        val source=File(app.cacheDir,"volume-qa-challenge")
        check(source.isFile && source.length()==48L)
        val bytes=source.readBytes();check(bytes.size==48)
        val witness=File(parent,".qa-volume-witness-v1")
        FileChannel.open(witness.toPath(),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,
            LinkOption.NOFOLLOW_LINKS).use { fd->
            val b=ByteBuffer.wrap(bytes)
            while(b.hasRemaining())check(fd.write(b)>0)
            fd.force(true)
        }
        val vol=if(ext!=null) app.getSystemService(StorageManager::class.java)?.getStorageVolume(parent) else null
        val ds=Os.stat(parent.path);val fs=Os.lstat(witness.path)
        val data=JSONObject().put("pid",Process.myPid()).put("uid",Process.myUid())
            .put("selected",parent.path).put("external",ext?.path ?: JSONObject.NULL).put("files",files.path)
            .put("media",ext?.let { Environment.getExternalStorageState(it) } ?: JSONObject.NULL)
            .put("volume",vol?.directory?.canonicalPath ?: JSONObject.NULL)
            .put("primary",vol?.isPrimary ?: JSONObject.NULL).put("emulated",vol?.isEmulated ?: JSONObject.NULL)
            .put("uuid",vol?.uuid ?: JSONObject.NULL)
            .put("dirDev",ds.st_dev).put("dirIno",ds.st_ino).put("fileDev",fs.st_dev).put("fileIno",fs.st_ino)
        publish("volume-context",data.toString())
        Log.i("QaNativeLease","VOLUME_APP_CONTEXT "+data.toString())
        publish("volume-child",readAgain(app,parent))
    }

    fun readAgain(app:Context,models:File):String {
        val parent=models.canonicalFile
        val exe=File(app.applicationInfo.nativeLibraryDir,"libqa_volumeprobe.so")
        val child=ProcessBuilder(exe.absolutePath,parent.path).redirectErrorStream(true).start()
        if(!child.waitFor(10,TimeUnit.SECONDS)){child.destroyForcibly();error("Volume witness process timed out")}
        val line=child.inputStream.bufferedReader(Charsets.US_ASCII).use { it.readText() }.trim()
        check(line.length<=512 && child.exitValue()==0){"Independent volume child exit="+child.exitValue()+" "+line.take(200)}
        return line
    }
}
