package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.util.Xml
import android.system.Os
import android.system.OsConstants
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import org.xmlpull.v1.XmlPullParser

/** Disposable, single pinned successor only. No recovery of an absent, PREPARING,
 * completed or foreign row. Never modify journal, provider, owner or stage here. */
internal object QaSuccessorContinuation {
    private const val NAME="qa-retirement-provider.bin"
    private const val URL="http://127.0.0.1:37371/retirement-provider"
    private const val TOTAL=4194304L
    private const val PREF="studio_model_downloads_v1"
    private fun need(ok:Boolean) { if(!ok) throw IOException("Exact live retired successor is not qualified") }
    private fun absent(f:File)=ExclusiveTransferSlot.attributes(f.toPath())==null
    private fun diskJournal(file:File):Map<String,Any> {
        val a=ExclusiveTransferSlot.attributes(file.toPath()) ?: throw IOException("Missing journal")
        need(a.isRegularFile && a.size() in 1L..4096L)
        val raw=Files.newInputStream(file.toPath(),NOFOLLOW_LINKS).use{input->
            val buf=ByteArray(4097);var n=0
            while(n<buf.size){
                val count=input.read(buf,n,buf.size-n)
                if(count<0)break
                need(count>0);n+=count
            }
            buf.copyOf(n)
        }
        need(raw.size in 1..4096 && !raw.toString(Charsets.UTF_8).contains("<!"))
        val p=Xml.newPullParser().apply{setInput(ByteArrayInputStream(raw),"UTF-8")}
        need(p.nextTag()==XmlPullParser.START_TAG && p.name=="map" && p.attributeCount==0)
        val entries=mutableMapOf<String,Any>()
        while(p.nextTag()==XmlPullParser.START_TAG){
            need(p.namespace.isNullOrEmpty())
            val key=p.getAttributeValue(null,"name") ?: throw IOException("Missing journal key")
            need(!entries.containsKey(key))
            val value:Any=when(p.name){
                "long"->{
                    need(p.attributeCount==2)
                    val v=p.getAttributeValue(null,"value")?.toLongOrNull() ?: throw IOException("Invalid journal row")
                    need(p.nextTag()==XmlPullParser.END_TAG && p.name=="long");v
                }
                "string"->{need(p.attributeCount==1);p.nextText()}
                else->throw IOException("Unknown journal entry")
            }
            entries[key]=value;need(entries.size<=3)
        }
        need(p.eventType==XmlPullParser.END_TAG && p.name=="map")
        var end=p.next()
        while(end==XmlPullParser.TEXT && p.text.isNullOrBlank())end=p.next()
        need(end==XmlPullParser.END_DOCUMENT)
        return entries
    }
    private fun noOtherStages(dir:File,allowed:String?,required:Boolean) {
        val path=dir.toPath();val attrs=ExclusiveTransferSlot.attributes(path)
        if(attrs==null && !required)return
        need(attrs?.isDirectory==true)
        Files.newDirectoryStream(path).use{entries->
            for(p in entries){
                val n=p.fileName.toString()
                if(n.endsWith(".part",ignoreCase=true) ||
                    (n.startsWith(".studio-model-restore-") && n.endsWith(".partial",ignoreCase=true)))
                    need(n==allowed)
            }
        }
    }
    fun qualify(ctx:Context,models:File):Long {
        val ext=ctx.getExternalFilesDir(null) ?: throw IOException("Provider volume absent")
        need(Environment.getExternalStorageState(ext)==Environment.MEDIA_MOUNTED &&
            models.canonicalFile==File(ext,"studio-models").canonicalFile)
        val xml=File(ctx.dataDir,"shared_prefs/"+PREF+".xml")
        for(s in listOf(".bak",".new",".tmp"))need(absent(File(xml.path+s)))
        for(s in listOf("",".bak",".new"))need(absent(File(ctx.noBackupFilesDir,"studio-parked-download-v1.json"+s)))
        val prefs=ctx.getSharedPreferences(PREF,Context.MODE_PRIVATE)
        val id=prefs.all[NAME] as? Long ?: throw IOException("No issued provider ID")
        val token=prefs.all["stage:"+NAME] as? String ?: throw IOException("Missing issued token")
        need(id>0L && UUID.fromString(token).toString()==token)
        val expected=mapOf(NAME to id,"stage:"+NAME to token,"request-source:"+NAME to URL)
        need(diskJournal(xml)==expected && prefs.all==expected)
        val stageName=NAME+"."+token+".part"
        val stage=File(models,stageName)
        need(absent(File(models,NAME)))
        val a=ExclusiveTransferSlot.attributes(stage.toPath()) ?: throw IOException("Missing issued stage")
        need(a.isRegularFile && a.size() in 1L..TOTAL)
        val inode=Os.lstat(stage.path)
        need(OsConstants.S_ISREG(inode.st_mode) && inode.st_nlink==1L && inode.st_size in 1L..TOTAL)
        noOtherStages(models,stageName,true)
        noOtherStages(File(ctx.filesDir,"studio/models"),null,false)
        noOtherStages(File(ctx.filesDir,"studio/studio-models"),null,false)
        val dm=ctx.getSystemService(DownloadManager::class.java) ?: throw IOException("DownloadManager unavailable")
        requireNotNull(dm.query(DownloadManager.Query())).use{c->
            need(c.moveToFirst())
            fun number(n:String)=c.getLong(c.getColumnIndexOrThrow(n))
            fun text(n:String)=c.getString(c.getColumnIndexOrThrow(n))
            need(number(DownloadManager.COLUMN_ID)==id &&
                number(DownloadManager.COLUMN_STATUS)==DownloadManager.STATUS_RUNNING.toLong() &&
                number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)==TOTAL &&
                number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR) in 1L until TOTAL &&
                text(DownloadManager.COLUMN_URI)==URL &&
                text(DownloadManager.COLUMN_DESCRIPTION)=="Download continues if you leave the app. Ref: "+token &&
                text(DownloadManager.COLUMN_LOCAL_URI)==Uri.fromFile(stage).toString() && !c.moveToNext())
        }
        val after=ExclusiveTransferSlot.attributes(stage.toPath()) ?: throw IOException("Issued stage disappeared")
        val current=Os.lstat(stage.path)
        need(after.isRegularFile && OsConstants.S_ISREG(current.st_mode) && current.st_nlink==1L &&
            current.st_dev==inode.st_dev && current.st_ino==inode.st_ino)
        need(diskJournal(xml)==expected && prefs.all==expected)
        return id
    }
}
