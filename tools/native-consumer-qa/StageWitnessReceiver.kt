package com.studiosubtitle

import android.app.Application
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Process
import android.util.Base64
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

/** Disposable QA APK only, isolated ordinary app process. No ViewModel/StudioStore constructor,
 * stage creation or file mutation. The private random session handle admits only fixed operations
 * in this test install; neither path nor expected file bytes nor expected row values are arguments. */
class StageWitnessReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        setResult(0,null,null)
        if (!isOrderedBroadcast || intent.action!="com.studiosubtitle.qa.OBSERVE" ||
            Application.getProcessName()!="com.studiosubtitle:stagewitness") return
        val tag=intent.getStringExtra("session") ?: return
        val nonce=intent.getStringExtra("nonce") ?: return
        val hex=Regex("[0-9a-f]{32}")
        if (!hex.matches(tag)||!hex.matches(nonce)) return
        val handle=File(context.cacheDir,"stage-witness-session")
        if(!handle.isFile || handle.length()!=32L || handle.readText(Charsets.US_ASCII)!=tag)return
        try {
            val mode=requireNotNull(intent.getStringExtra("mode"))
            val token=intent.getStringExtra("token")
            check((mode=="quiet" && token==null) || (mode in setOf("stage","final") &&
                token!=null && UUID.fromString(token).toString()==token))
            val ext=requireNotNull(context.getExternalFilesDir(null)).canonicalFile
            val parent=File(ext,"studio-models") // Do not create/repair a missing selected directory.
            val exe=File(context.applicationInfo.nativeLibraryDir,"libqa_volumeprobe.so")
            val cmd=mutableListOf(exe.absolutePath,parent.absolutePath,mode)
            if(token!=null)cmd.add(token)
            val child=ProcessBuilder(cmd).redirectErrorStream(true).start()
            // Success and failure records are bounded by the native encoder (<2 KiB).
            if(!child.waitFor(6,TimeUnit.SECONDS)){child.destroyForcibly();error("bounded reader timed out")}
            val report=child.inputStream.bufferedReader(Charsets.US_ASCII).use{it.readText()}.trim()
            check(child.exitValue()==0 && report.length in 1..3500){"native "+child.exitValue()+" "+report.take(120)}
            val dm=requireNotNull(context.getSystemService(DownloadManager::class.java))
            val rows=JSONArray()
            requireNotNull(dm.query(DownloadManager.Query())).use { c->
                while(c.moveToNext()){
                    check(rows.length()<4)
                    fun number(n:String)=c.getLong(c.getColumnIndexOrThrow(n))
                    fun text(n:String):Any=c.getString(c.getColumnIndexOrThrow(n)) ?: JSONObject.NULL
                    rows.put(JSONObject().put("id",number(DownloadManager.COLUMN_ID))
                        .put("status",number(DownloadManager.COLUMN_STATUS))
                        .put("count",number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        .put("total",number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                        .put("uri",text(DownloadManager.COLUMN_URI)).put("local",text(DownloadManager.COLUMN_LOCAL_URI))
                        .put("description",text(DownloadManager.COLUMN_DESCRIPTION)))
                }
            }
            fun enc(s:String)=Base64.encodeToString(s.toByteArray(Charsets.US_ASCII),
                Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            setResult(47,listOf(nonce,Process.myPid().toString(),enc(report),enc(rows.toString())).joinToString("|"),null)
        } catch(e:Exception) {
            setResult(41,(e.javaClass.simpleName+": "+e.message.orEmpty()).replace(Regex("[\\r\\n]")," ").take(180),null)
        }
    }
}
