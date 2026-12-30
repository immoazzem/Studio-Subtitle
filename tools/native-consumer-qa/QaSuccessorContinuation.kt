package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Process
import android.util.Xml
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import org.xmlpull.v1.XmlPullParser

/** Disposable, single pinned successor only. Never modify journal, provider, owner
 * or stage here. Only the default-process admission callback may bind a lease.
 * A live lease is an in-memory exclusive observation fence, not durable authority. */
internal object QaSuccessorContinuation {
    private const val NAME="qa-retirement-provider.bin"
    private const val URL="http://127.0.0.1:37371/retirement-provider"
    private const val TOTAL=4194304L
    private const val PIN="342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef"
    private const val PREF="studio_model_downloads_v1"
    val model=StudioModels.Model(NAME,URL,TOTAL,PIN)

    sealed interface Lease
    sealed interface Grant {
        val id:Long
        val token:String
    }
    private class ObserverLease:Lease
    private data class Identity(val dev:Long,val ino:Long)
    private data class Stamp(val identity:Identity,val size:Long,val mode:Int,val cs:Long,val cn:Long,
                             val ms:Long,val mn:Long)
    private data class Witness(val stamp:Stamp,val digest:String)
    private data class Raw(val stamp:Stamp,val bytes:ByteArray) {
        fun witness()=Witness(stamp,BoundModelJob.digest(bytes))
    }
    private data class Retirement(val owner:Witness,val permit:Witness,val decision:Witness)
    private data class Journal(val entries:Map<String,Any>,val witness:Witness)
    private data class Evidence(val root:String,val directory:String,val directoryIdentity:Identity,
                                val id:Long,val token:String,val journal:Journal,val retirement:Retirement,
                                val stage:Identity,val pinned:StudioModels.Model)
    private class IssuedGrant(val lease:ObserverLease,val evidence:Evidence):Grant {
        override val id:Long get()=evidence.id
        override val token:String get()=evidence.token
    }
    private var active:ObserverLease?=null
    private var bound:IssuedGrant?=null
    private fun held()=ExclusiveTransferSlot.Held("Exact live retired successor is not qualified")
    private fun need(ok:Boolean) { if(!ok) throw held() }
    private fun <T> qualifyOnly(action:()->T):T = try { action() }
        catch(e:ExclusiveTransferSlot.Held){throw e}
        catch(e:Exception){throw held().also{it.initCause(e)}}

    /** Startup locator only; passing this does not permit any observation. */
    fun selected(ctx:Context):Boolean =
        ctx.getSharedPreferences(PREF,Context.MODE_PRIVATE).contains(NAME) &&
            !absent(File(ctx.noBackupFilesDir,"studio-transfer-retire-decision"))

    /** Must run before entering original retirement admission; no thread-local bypass. */
    @Synchronized fun enter():Lease {
        need(active==null && bound==null)
        return ObserverLease().also{active=it}
    }

    /** Caller is still inside qualified original retirement admission here. */
    @Synchronized fun bind(ctx:Context,models:File,lease:Lease):Grant {
        need(lease===active && lease is ObserverLease && bound==null)
        val owner=lease as ObserverLease
        val evidence=qualifyOnly{snapshot(ctx,models)}
        return IssuedGrant(owner,evidence).also{bound=it}
    }

    /** Must precede every actual observation iteration and the ordinary publish
     * boundary. Equal-looking values and a newly issued ID/token are not authority. */
    @Synchronized fun checkCurrent(ctx:Context,models:File,lease:Lease,grant:Grant) {
        need(lease===active && grant===bound && grant is IssuedGrant)
        val current=grant as IssuedGrant
        need(current.lease===lease)
        need(qualifyOnly{snapshot(ctx,models)}==current.evidence)
    }

    /** Test control for stale/foreign selection claims; never produces a new grant. */
    @Synchronized fun checkSelection(ctx:Context,models:File,lease:Lease,grant:Grant,
                                     row:Long,token:String) {
        need(row==grant.id && token==grant.token)
        checkCurrent(ctx,models,lease,grant)
    }

    @Synchronized fun leave(lease:Lease) {
        need(lease===active && lease is ObserverLease)
        bound=null
        active=null
    }

    private fun absent(f:File)=ExclusiveTransferSlot.attributes(f.toPath())==null
    private fun identity(s:StructStat):Identity {
        need(s.st_dev>=0L && s.st_ino>0L)
        return Identity(s.st_dev,s.st_ino)
    }
    private fun stamp(s:StructStat)=Stamp(identity(s),s.st_size,s.st_mode,
        s.st_ctim.tv_sec,s.st_ctim.tv_nsec,s.st_mtim.tv_sec,s.st_mtim.tv_nsec)
    private fun ordinaryStamp(s:StructStat,maximum:Int):Stamp {
        need(OsConstants.S_ISREG(s.st_mode) && s.st_nlink==1L &&
            s.st_uid==Process.myUid() && s.st_size in 1L..maximum.toLong())
        return stamp(s)
    }

    /** A bounded raw read from the same ordinary inode, including descriptor/path
     * checks before and after. No sidecar is adopted or removed. */
    private fun readOrdinary(file:File,maximum:Int):Raw {
        need(maximum in 1..4096)
        val original=ordinaryStamp(Os.lstat(file.path),maximum)
        val fd=Os.open(file.path,OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or
            OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC,0)
        val raw=try {
            need(ordinaryStamp(Os.fstat(fd),maximum)==original)
            val buf=ByteArray(maximum+1);var n=0
            while(n<buf.size){
                val count=Os.read(fd,buf,n,buf.size-n)
                if(count==0)break
                need(count>0);n+=count
            }
            need(n.toLong()==original.size && ordinaryStamp(Os.fstat(fd),maximum)==original)
            buf.copyOf(n)
        } finally { Os.close(fd) }
        need(ordinaryStamp(Os.lstat(file.path),maximum)==original)
        return Raw(original,raw)
    }

    /** Full original owner/committed-retirement bytes have already been authenticated
     * under admission at bind. Retain their full fingerprints for every live recheck;
     * do not reopen old SQL, bank files or their writer locks here. */
    private fun retirement(root:String):Retirement {
        val owner=readOrdinary(File(root,"studio-model-owner-v1"),768).witness()
        val permit=readOrdinary(File(root,"studio-transfer-retire-permit"),2048).witness()
        val decision=readOrdinary(File(root,"studio-transfer-retire-decision"),2048).witness()
        need((permit.stamp.mode and 511)==256 && (decision.stamp.mode and 511)==256 &&
            setOf(owner.stamp.identity,permit.stamp.identity,decision.stamp.identity).size==3)
        return Retirement(owner,permit,decision)
    }

    private fun diskJournal(file:File):Journal {
        val source=readOrdinary(file,4096)
        val raw=source.bytes
        need(raw.size in 1..4096 && !raw.toString(Charsets.UTF_8).contains("<!"))
        val p=Xml.newPullParser().apply{setInput(ByteArrayInputStream(raw),"UTF-8")}
        need(p.nextTag()==XmlPullParser.START_TAG && p.name=="map" &&
            p.attributeCount==0 && p.namespace.isNullOrEmpty())
        val entries=mutableMapOf<String,Any>()
        while(p.nextTag()==XmlPullParser.START_TAG){
            need(p.namespace.isNullOrEmpty())
            val key=p.getAttributeValue(null,"name") ?: throw held()
            need(!entries.containsKey(key))
            val value:Any=when(p.name){
                "long"->{
                    need(p.attributeCount==2)
                    val v=p.getAttributeValue(null,"value")?.toLongOrNull() ?: throw held()
                    need(p.nextTag()==XmlPullParser.END_TAG && p.name=="long");v
                }
                "string"->{need(p.attributeCount==1);p.nextText()}
                else->throw held()
            }
            entries[key]=value;need(entries.size<=3)
        }
        need(p.eventType==XmlPullParser.END_TAG && p.name=="map")
        var end=p.next()
        while(end==XmlPullParser.TEXT && p.text.isNullOrBlank())end=p.next()
        need(end==XmlPullParser.END_DOCUMENT)
        return Journal(entries.toMap(),source.witness())
    }

    private fun noOtherStages(dir:File,allowed:String?,required:Boolean) {
        val path=dir.toPath();val attrs=ExclusiveTransferSlot.attributes(path)
        if(attrs==null && !required)return
        need(attrs?.isDirectory==true)
        Files.newDirectoryStream(path).use{entries->
            for(p in entries){
                val n=p.fileName.toString()
                if(n.startsWith(NAME,ignoreCase=true) || n.endsWith(".part",ignoreCase=true) ||
                    (n.startsWith(".studio-model-restore-") && n.endsWith(".partial",ignoreCase=true)))
                    need(n==allowed)
            }
        }
    }

    private fun noSidecars(ctx:Context,xml:File) {
        for(s in listOf(".bak",".new",".tmp"))need(absent(File(xml.path+s)))
        for(s in listOf("",".bak",".new"))need(absent(File(ctx.noBackupFilesDir,"studio-parked-download-v1.json"+s)))
    }

    private fun quietExceptStage(ctx:Context,models:File,stageName:String) {
        need(absent(File(models,NAME)))
        noOtherStages(models,stageName,true)
        noOtherStages(File(ctx.filesDir,"studio/models"),null,false)
        noOtherStages(File(ctx.filesDir,"studio/studio-models"),null,false)
    }

    private fun stageStat(stage:File):StructStat {
        val a=ExclusiveTransferSlot.attributes(stage.toPath()) ?: throw held()
        val s=Os.lstat(stage.path)
        need(a.isRegularFile && OsConstants.S_ISREG(s.st_mode) &&
            s.st_nlink==1L && s.st_size in 1L..TOTAL)
        return s
    }

    private fun directoryIdentity(models:File):Identity {
        val s=Os.lstat(models.path)
        need(OsConstants.S_ISDIR(s.st_mode))
        return identity(s)
    }

    private fun snapshot(ctx:Context,models:File):Evidence {
        val ext=ctx.getExternalFilesDir(null) ?: throw held()
        val directory=File(ext,"studio-models").canonicalFile
        need(Environment.getExternalStorageState(ext)==Environment.MEDIA_MOUNTED &&
            models.canonicalFile==directory)
        val root=ctx.noBackupFilesDir.canonicalPath
        val originalRetirement=retirement(root)
        val directoryStamp=directoryIdentity(models)
        val xml=File(ctx.dataDir,"shared_prefs/"+PREF+".xml")
        noSidecars(ctx,xml)
        val prefs=ctx.getSharedPreferences(PREF,Context.MODE_PRIVATE)
        val first=prefs.all
        val id=first[NAME] as? Long ?: throw held()
        val token=first["stage:"+NAME] as? String ?: throw held()
        need(id>0L && token.length==36 && UUID.fromString(token).toString()==token)
        val expected=mapOf(NAME to id,"stage:"+NAME to token,"request-source:"+NAME to URL)
        val journal=diskJournal(xml)
        need(journal.entries==expected && first==expected)
        val stageName=NAME+"."+token+".part"
        val stage=File(models,stageName)
        quietExceptStage(ctx,models,stageName)
        val before=stageStat(stage)
        val dm=ctx.getSystemService(DownloadManager::class.java) ?: throw held()
        val successful=requireNotNull(dm.query(DownloadManager.Query())).use{c->
            need(c.moveToFirst())
            fun number(n:String):Long {
                val i=c.getColumnIndexOrThrow(n);need(!c.isNull(i));return c.getLong(i)
            }
            fun text(n:String):String {
                val i=c.getColumnIndexOrThrow(n);need(!c.isNull(i));return c.getString(i)
            }
            val status=number(DownloadManager.COLUMN_STATUS)
            val count=number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
            val done=status==DownloadManager.STATUS_SUCCESSFUL.toLong()
            need(number(DownloadManager.COLUMN_ID)==id &&
                number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)==TOTAL &&
                ((status==DownloadManager.STATUS_RUNNING.toLong() && count in 1L..TOTAL) ||
                    (done && count==TOTAL)) &&
                text(DownloadManager.COLUMN_URI)==URL &&
                text(DownloadManager.COLUMN_DESCRIPTION)=="Download continues if you leave the app. Ref: "+token &&
                text(DownloadManager.COLUMN_LOCAL_URI)==Uri.fromFile(stage).toString() && !c.moveToNext())
            done
        }
        val after=stageStat(stage)
        need(identity(after)==identity(before) && (!successful || after.st_size==TOTAL))
        quietExceptStage(ctx,models,stageName)
        noSidecars(ctx,xml)
        need(directoryIdentity(models)==directoryStamp && diskJournal(xml)==journal && prefs.all==expected &&
            retirement(root)==originalRetirement)
        return Evidence(root,directory.path,directoryStamp,id,token,journal,originalRetirement,identity(before),model)
    }
}
