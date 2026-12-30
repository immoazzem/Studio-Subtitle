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
import java.nio.file.Files
import java.util.UUID
import org.xmlpull.v1.XmlPullParser

/** Disposable, single pinned successor only. The sole permitted mutation before
 * independent pin verification/publication is -2 -> the proven positive ID.
 * Both discovery and persistence run under the original retirement admission.
 * No caller-supplied row ID, token, test marker or stage can authorize recovery. */
internal object QaSuccessorContinuation {
    private const val NAME="qa-retirement-provider.bin"
    private const val URL="http://127.0.0.1:37371/retirement-provider"
    private const val TOTAL=4194304L
    private const val PIN="342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef"
    private const val PREF="studio_model_downloads_v1"
    private const val PREPARING=-2L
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
    // A bounded provider projection. A second row is conclusive ambiguity: never
    // filter it out just because its description looks unrelated.
    private data class Provider(val id:Long,val total:Long,val status:Long,val count:Long,
                                val uri:String,val description:String,val local:String)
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

    private fun owner(lease:Lease):ObserverLease {
        need(lease===active && lease is ObserverLease && bound==null)
        return lease as ObserverLease
    }
    private fun issued(owner:ObserverLease,evidence:Evidence):Grant =
        IssuedGrant(owner,evidence).also{bound=it}

    /** Negative rehearsal only. No provider/journal/lease-selecting writes.
     * This grant expires before the sole positive ordinary Activity restore. */
    @Synchronized fun previewPreparing(ctx:Context,models:File,lease:Lease):Grant {
        val owner=owner(lease)
        val e=qualifyOnly{snapshot(ctx,models)}
        need(e.journal.entries[NAME]==PREPARING)
        return issued(owner,e)
    }

    /** Only inside the verified original retirement callback, while its exclusive
     * admission, retired generation and bank fences are still held. Re-read
     * BOTH inventories before the one allowed write. In particular, never call
     * general trackedId() to select a looser match or clean up a failed case. */
    @Synchronized fun bind(ctx:Context,models:File,lease:Lease):Grant {
        val owner=owner(lease)
        val e=qualifyOnly {
            val before=snapshot(ctx,models)
            if(before.journal.entries[NAME]!=PREPARING) before else {
                need(snapshot(ctx,models)==before)
                val prefs=ctx.getSharedPreferences(PREF,Context.MODE_PRIVATE)
                need(prefs.all==before.journal.entries)
                need(prefs.edit().putLong(NAME,before.id).commit())
                val after=snapshot(ctx,models)
                verifyPromotion(before,after)
                after
            }
        }
        return issued(owner,e)
    }
    private fun verifyPromotion(before:Evidence,after:Evidence) {
        need(before.journal.entries[NAME]==PREPARING && before.id>0L &&
            after.journal.entries==before.journal.entries + (NAME to before.id) &&
            after.journal.witness.digest!=before.journal.witness.digest &&
            before.copy(journal=after.journal)==after)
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
        // The provider may be writing: bind stable identity, not live ctime/size.
        // No read, write, create or rename; reject path/descriptor substitution.
        val fd=Os.open(stage.path,OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or
            OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC,0)
        try {
            val opened=Os.fstat(fd)
            need(OsConstants.S_ISREG(opened.st_mode) && opened.st_nlink==1L &&
                opened.st_size in 1L..TOTAL && identity(opened)==identity(s))
            val current=Os.lstat(stage.path)
            need(OsConstants.S_ISREG(current.st_mode) && current.st_nlink==1L &&
                current.st_size in 1L..TOTAL && identity(current)==identity(opened))
            return current
        } finally { Os.close(fd) }
    }

    private fun directoryIdentity(models:File):Identity {
        val s=Os.lstat(models.path)
        need(OsConstants.S_ISDIR(s.st_mode))
        return identity(s)
    }

    private fun providerRows(ctx:Context):List<Provider> {
        val dm=ctx.getSystemService(DownloadManager::class.java) ?: throw held()
        return requireNotNull(dm.query(DownloadManager.Query())).use { c->
            val rows=ArrayList<Provider>(1)
            fun number(n:String):Long {
                val i=c.getColumnIndexOrThrow(n);need(!c.isNull(i));return c.getLong(i)
            }
            fun text(n:String):String {
                val i=c.getColumnIndexOrThrow(n);need(!c.isNull(i));return c.getString(i)
            }
            while(c.moveToNext()){
                need(rows.isEmpty())
                rows.add(Provider(number(DownloadManager.COLUMN_ID),number(DownloadManager.COLUMN_TOTAL_SIZE_BYTES),
                    number(DownloadManager.COLUMN_STATUS),number(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR),
                    text(DownloadManager.COLUMN_URI),text(DownloadManager.COLUMN_DESCRIPTION),
                    text(DownloadManager.COLUMN_LOCAL_URI)))
            }
            rows
        }
    }

    private fun exactRow(rows:List<Provider>,stored:Long,token:String,stageUri:String):Provider {
        need(rows.size==1)
        val r=rows.single()
        need(r.id>0L && (stored==PREPARING || stored==r.id) && r.total==TOTAL &&
            ((r.status==DownloadManager.STATUS_RUNNING.toLong() && r.count in 1L..TOTAL) ||
             (r.status==DownloadManager.STATUS_SUCCESSFUL.toLong() && r.count==TOTAL)) &&
            r.uri==URL && r.description=="Download continues if you leave the app. Ref: "+token &&
            r.local==stageUri)
        return r
    }
    private fun snapshot(ctx:Context,models:File,project:(List<Provider>)->List<Provider> = {it}):Evidence {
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
        val stored=first[NAME] as? Long ?: throw held()
        val token=first["stage:"+NAME] as? String ?: throw held()
        need((stored==PREPARING || stored>0L) && token.length==36 && UUID.fromString(token).toString()==token)
        val expected=mapOf(NAME to stored,"stage:"+NAME to token,"request-source:"+NAME to URL)
        val journal=diskJournal(xml)
        need(journal.entries==expected && first==expected)
        val stageName=NAME+"."+token+".part"
        val stage=File(models,stageName)
        quietExceptStage(ctx,models,stageName)
        val before=stageStat(stage)
        val row=exactRow(project(providerRows(ctx)),stored,token,Uri.fromFile(stage).toString())
        val after=stageStat(stage)
        need(identity(after)==identity(before) &&
            (row.status!=DownloadManager.STATUS_SUCCESSFUL.toLong() || after.st_size==TOTAL))
        quietExceptStage(ctx,models,stageName)
        noSidecars(ctx,xml)
        need(directoryIdentity(models)==directoryStamp && diskJournal(xml)==journal && prefs.all==expected &&
            retirement(root)==originalRetirement)
        return Evidence(root,directory.path,directoryStamp,row.id,token,journal,originalRetirement,identity(before),model)
    }

    /** Instrumentation-only negatives. Start from the sole REAL live binder row,
     * project loss/ambiguity/field mismatch through the same exact qualifier.
     * Never insert, alter or remove a real OS row to create a negative control. */
    @Synchronized fun assertPreparingRefusals(ctx:Context,models:File) {
        val baseline=snapshot(ctx,models)
        need(baseline.journal.entries[NAME]==PREPARING)
        fun refused(projection:(List<Provider>)->List<Provider>) {
            try { snapshot(ctx,models,projection) } catch(_:ExclusiveTransferSlot.Held){return}
            throw AssertionError("Ambiguous or mismatched PREPARING projection was admitted")
        }
        refused{emptyList()}
        refused{it+it.single().copy(id=it.single().id+1L)}
        refused{it+it.single().copy(uri=URL+"/unrelated")}
        refused{listOf(it.single().copy(id=0L))}
        refused{listOf(it.single().copy(uri=URL+"/other"))}
        refused{listOf(it.single().copy(description="different token"))}
        refused{listOf(it.single().copy(local=it.single().local+".other"))}
        refused{listOf(it.single().copy(local=""))}
        refused{listOf(it.single().copy(total=TOTAL-1L))}
        refused{listOf(it.single().copy(status=DownloadManager.STATUS_FAILED.toLong()))}
        need(snapshot(ctx,models)==baseline)
    }
}
