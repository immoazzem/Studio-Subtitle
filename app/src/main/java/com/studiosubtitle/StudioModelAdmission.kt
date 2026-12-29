package com.studiosubtitle

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.os.Environment
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID

/** Process/OS ownership only, not byte accounting. Every Studio enqueue runs in its app's
 * default process; SharedPreferences is not a multiprocess database. Refuse an added process.
 * Only an explicitly selected debug fixture has an owned Pipeline worker. */
internal class StudioModelAdmission(private val ctx: Context, private val models: File) {
    internal val slot=ExclusiveTransferSlot(ctx.noBackupFilesDir.toPath())
    private fun held(reason:String): Nothing = throw ExclusiveTransferSlot.Held("Model download slot held: $reason.")
    private fun inDefaultProcess() {
        if (Application.getProcessName()!=ctx.applicationInfo.processName) held("unexpected app process")
    }
    fun legacy(enqueue:()->Unit) { inDefaultProcess();slot.legacy { enqueue() } }
    fun acquireOwned(model:BoundModelJob.Spec): UUID { inDefaultProcess();return slot.claim(model) { requireLegacyIdle() } }
    fun open(generation:UUID, model:BoundModelJob.Spec):BoundModelJob {
        inDefaultProcess();return slot.open(generation,model)
    }
    fun release(generation:UUID, model:BoundModelJob.Spec) { inDefaultProcess();slot.release(generation,model) }
    // Android SharedPreferences can cache a value on a failed commit or parse malformed XML as
    // empty. Refuse old backups and unrecognized disk records; never ask legacy recovery to adopt,
    // clear or reconstruct anything. Missing XML is normal for a new install.
    private fun checkQuietJournal() {
        val name="studio_model_downloads_v1"
        val xml=File(ctx.dataDir,"shared_prefs/$name.xml")
        for(suffix in listOf(".bak",".new",".tmp")) {
            if(ExclusiveTransferSlot.attributes(File(xml.path+suffix).toPath())!=null) held("unresolved legacy journal")
        }
        if(ctx.getSharedPreferences(name,Context.MODE_PRIVATE).all.isNotEmpty()) held("existing legacy journal")
        val p=xml.toPath()
        val a=ExclusiveTransferSlot.attributes(p) ?: return
        if(!a.isRegularFile || a.size() !in 1L..65_536L) held("unrecognized legacy journal")
        // Bound *the read*, not just its earlier stat. Do not allow DTDs or nested records.
        val bytes=ByteArrayOutputStream()
        Files.newInputStream(p,NOFOLLOW_LINKS).use { input ->
            val buf=ByteArray(2048)
            while(true) {
                val n=input.read(buf); if(n<0) break
                if(n==0 || bytes.size()+n>65_536) held("unrecognized legacy journal")
                bytes.write(buf,0,n)
            }
        }
        val raw=bytes.toByteArray()
        if(raw.toString(Charsets.UTF_8).contains("<!")) held("unrecognized legacy journal")
        val parser=Xml.newPullParser().apply { setInput(ByteArrayInputStream(raw),"UTF-8") }
        var opened=false;var closed=false
        while(true) when(parser.nextToken()) {
            XmlPullParser.START_TAG -> {
                if(opened || closed || parser.name!="map" || parser.attributeCount!=0 || !parser.namespace.isNullOrEmpty()) held("nonempty legacy journal")
                opened=true
            }
            XmlPullParser.END_TAG -> {
                if(!opened || closed || parser.name!="map") held("unrecognized legacy journal");closed=true
            }
            XmlPullParser.TEXT, XmlPullParser.IGNORABLE_WHITESPACE -> if(!parser.text.isNullOrBlank()) held("unrecognized legacy journal")
            XmlPullParser.END_DOCUMENT -> { if(!closed) held("unrecognized legacy journal");return }
            else -> held("unrecognized legacy journal")
        }
    }
    private fun noStage(dir:File,required:Boolean) {
        val path=dir.toPath();val attrs=ExclusiveTransferSlot.attributes(path)
        if(attrs==null && !required) return
        if(attrs?.isDirectory!=true) held("unavailable model directory")
        Files.newDirectoryStream(path).use { files->
            if(files.any { p -> val n=p.fileName.toString(); n.endsWith(".part",ignoreCase=true) ||
                    (n.startsWith(".studio-model-restore-") && n.endsWith(".partial")) }) held("unresolved model stage")
        }
    }
    internal fun requireLegacyIdle() {
        inDefaultProcess()
        try {
            checkQuietJournal()
            for(suffix in listOf("",".bak",".new")) {
                if(ExclusiveTransferSlot.attributes(File(ctx.noBackupFilesDir,"studio-parked-download-v1.json"+suffix).toPath())!=null)
                    held("unresolved parked selection")
            }
            val external=ctx.getExternalFilesDir(null) ?: held("unavailable model volume")
            if(Environment.getExternalStorageState(external)!=Environment.MEDIA_MOUNTED ||
                models.canonicalFile!=File(external,"studio-models").canonicalFile) held("unconfirmed model volume")
            noStage(models,true)
            noStage(File(ctx.filesDir,"studio/models"),false) // StudioStore.legacyModels
            noStage(File(ctx.filesDir,"studio/studio-models"),false) // older/fallback external-model location
            val dm=ctx.getSystemService(DownloadManager::class.java) ?: held("unavailable Android Downloads")
            val rows=dm.query(DownloadManager.Query()) ?: held("unknown Android inventory")
            rows.use { if(it.moveToFirst()) held("Android still lists a transfer") }
        } catch(e:ExclusiveTransferSlot.Held) { throw e }
        catch(e:Exception) { held("unreadable legacy inventory") }
    }
}
