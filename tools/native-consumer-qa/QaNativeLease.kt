package com.studiosubtitle

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID
import java.nio.file.Path

/** One HTTP-to-ORT lineage in the disposable overlay. The selected UUID is only a locator.
 * The actual SQLite terminal and transfer-generation writer are requalified on each cold open. */
internal object QaNativeLease {
    private const val MAX = 98333L
    private const val GATE_TIMEOUT_MS = 90000L
    private data class Scope(val root: File, val cache: File) {
        val qa get() = File(cache, "lease-qa")
    }
    private fun scope(ctx: Context) = Scope(ctx.noBackupFilesDir.canonicalFile, ctx.cacheDir.canonicalFile)
    private fun scope(cache: File): Scope {
        val canonical = cache.canonicalFile
        check(canonical.name == "cache" && canonical.parentFile?.name == "com.studiosubtitle")
        return Scope(File(checkNotNull(canonical.parentFile), "no_backup").canonicalFile,canonical)
    }
    private fun requireIo(value: Boolean, reason: String) = RollingBanks.require(value,reason)
    fun pin() = RollingBanks.Pin(QaModelCatalog.SIZE,QaModelCatalog.SHA)
    private fun qualified(stat: StructStat): String {
        requireIo(stat.st_uid == Process.myUid() && OsConstants.S_ISREG(stat.st_mode) && stat.st_nlink == 1L,
            "unqualified model fixture identity")
        return "${stat.st_dev} ${stat.st_ino} ${stat.st_ctim.tv_sec} ${stat.st_ctim.tv_nsec}"
    }
    private fun named(path: Path): String = try { qualified(Os.lstat(path.toString())) }
        catch (e: ErrnoException) { throw IOException("model fixture path unavailable",e) }
    private fun generation(s: Scope): UUID {
        val raw=markValue(s,"selected-job")
        val g=try{UUID.fromString(raw)}catch(e:IllegalArgumentException){throw IOException("bad generation locator",e)}
        requireIo(raw==g.toString(),"noncanonical generation locator")
        return g
    }
    fun recordRequested(ctx: Context) {
        val raw=ctx.getSharedPreferences("studio_owned_fixture_qa",0).getString("generation",null)
        requireIo(raw!=null && raw.length==36,"requested generation absent")
        val g=try{UUID.fromString(raw)}catch(e:IllegalArgumentException){throw IOException("bad requested generation",e)}
        requireIo(g.toString()==raw,"bad requested generation")
        val s=scope(ctx)
        // A hint can locate a generation only after its actual marker and per-job lock agree.
        ExclusiveTransferSlot(s.root.toPath()).open(g,OwnedFixtureWorker.SPEC).use{}
        if(Files.exists(File(s.qa,"selected-job").toPath(),NOFOLLOW_LINKS))
            requireIo(generation(s)==g,"never replace selected job")
        else writeMark(s,"selected-job",g.toString())
    }
    private fun authority(s: Scope)=QaSqlTerminal(s.root.toPath(),generation(s))
    private fun banks(s: Scope,sql: QaSqlTerminal)=RollingBanks(s.root.toPath(),MAX,sql)
    fun <T> withBanks(ctx: Context,action:(RollingBanks)->T): T {
        val s=scope(ctx);return authority(s).use{ action(banks(s,it)) }
    }
    fun inspect(ctx: Context)=withBanks(ctx){ it.inspect() }
    // The selected UUID is a hint, not authority: admission reopens the exact original
    // under admission -> generation -> exclusive bank for both prepare and commit.
    fun prepareRetirement(ctx: Context,key:String): String {
        val s=scope(ctx);val g=generation(s)
        val a=StudioModelAdmission(ctx.applicationContext,StudioStore(ctx).models)
        return QaOwnerHandoff.prepare(s.root.toPath(),g,key){a.requireLegacyIdle()}
    }
    fun retire(ctx: Context,key:String,offer:String) {
        val s=scope(ctx);val g=generation(s)
        val a=StudioModelAdmission(ctx.applicationContext,StudioStore(ctx).models)
        QaOwnerHandoff.commit(s.root.toPath(),g,key,offer){a.requireLegacyIdle()}
    }
    fun retired(ctx: Context,key:String,offer:String) {
        val s=scope(ctx)
        QaOwnerHandoff.verify(s.root.toPath(),generation(s),key,offer)
    }
    fun verifyTerminal(ctx: Context): String = QaCleanupTrace.role("terminal") { authority(scope(ctx)).use{it.binding()} }
    fun rejectWrongJob(ctx: Context): Boolean {
        val s=scope(ctx);val real=generation(s)
        val wrong=UUID(real.mostSignificantBits,real.leastSignificantBits xor 1L)
        return try{QaSqlTerminal(s.root.toPath(),wrong).use{};false}
        catch(e:ExclusiveTransferSlot.Held){true}
    }
    fun jobWriterRefused(ctx:Context):Boolean {
        val s=scope(ctx)
        return try{ExclusiveTransferSlot(s.root.toPath()).open(generation(s),OwnedFixtureWorker.SPEC).use{};false}
        catch(e:IOException){e.message?.contains("writer busy",true)==true}
    }
    private fun body(n: Int): ByteArray {
        check(n in 0..2)
        return ByteArray(257+n*173) { ((it*31+n*53+(it ushr 3)) and 255).toByte() }
    }
    private fun bodyPin(n: Int): RollingBanks.Pin = body(n).let { RollingBanks.Pin(it.size.toLong(),RollingBanks.digest(it)) }
    private fun bodySource(n: Int): RollingBanks.Source = RollingBanks.Source { ByteArrayInputStream(body(n)) }
    private fun writeMark(s: Scope,name: String,value: String) {
        check(name.matches(Regex("[a-z0-9-]{1,80}")))
        check(s.qa.mkdirs() || s.qa.isDirectory)
        val file=AtomicFile(File(s.qa,name))
        val stream=file.startWrite()
        try { stream.write((value+"\n").toByteArray(Charsets.US_ASCII));file.finishWrite(stream) }
        catch(t: Throwable){file.failWrite(stream);throw t}
    }
    private fun markValue(s: Scope,name: String): String {
        val f=File(s.qa,name).toPath()
        val a=ExclusiveTransferSlot.attributes(f)
        requireIo(a?.isRegularFile==true && a.size() in 1L..128L,"no exact selection locator")
        return Files.newInputStream(f,NOFOLLOW_LINKS).use{input->
            val raw=ByteArray(129);var i=0
            while(i<raw.size){val n=input.read(raw,i,raw.size-i);if(n<0)break;requireIo(n>0,"stalled locator");i+=n}
            requireIo(i in 2..128 && raw[i-1]==10.toByte(),"malformed locator")
            raw.copyOf(i-1).toString(Charsets.US_ASCII)
        }
    }
    private fun waitFor(s: Scope, name: String) {
        val end=SystemClock.elapsedRealtime()+GATE_TIMEOUT_MS
        while(!File(s.qa,name).isFile) {
            if(SystemClock.elapsedRealtime()>=end) throw IOException("fixture gate timed out: "+name)
            SystemClock.sleep(20)
        }
    }
    private fun terminal(s: Scope,sql: QaSqlTerminal,interrupt: Boolean): RollingBanks.Terminal {
        return object: RollingBanks.Terminal {
            private var passes=0
            override fun binding(): String = sql.binding()
            override fun open(): InputStream {
                val source=sql.open()
                if(!interrupt || ++passes!=2) return source
                return object: FilterInputStream(source) {
                    private var delivered=0
                    override fun read(b: ByteArray,off: Int,len: Int): Int {
                        if(delivered==128) {
                            writeMark(s,"writer-active",Process.myPid().toString())
                            SystemClock.sleep(GATE_TIMEOUT_MS)
                            throw IOException("external process kill was not exercised")
                        }
                        val n=super.read(b,off,minOf(len,128-delivered))
                        if(n>0) delivered+=n
                        return n
                    }
                }
            }
        }
    }
    fun dirtyAndHold(ctx: Context) {
        val s=scope(ctx)
        authority(s).use{ sql ->
            val b=banks(s,sql)
            writeMark(s,"sql-witness",sql.witness().removeSuffix("\n"))
            val first=b.fresh(bodyPin(0),bodySource(0))
            b.advanceTerminal(first.key,pin(),terminal(s,sql,true))
        }
        throw IOException("dirty writer should have been killed")
    }
    fun retry(ctx: Context): RollingBanks.Ticket {
        val s=scope(ctx)
        return authority(s).use{sql ->
            val b=banks(s,sql);val retried=b.retry(b.pending(),pin(),terminal(s,sql,false))
            requireIo(b.inspect().key==retried.key,"retry not committed")
            writeMark(s,"selected-key",retried.key)
            retried
        }
    }
    @Synchronized fun writerRefused(ctx: Context,expectedKey: String): Boolean {
        val h=checkNotNull(held)
        check(scope(ctx)==h.scope)
        // The competing bank operation is given the already-held source authority so that
        // it reaches the bank's own read/write fence rather than stopping at job admission.
        return try { banks(h.scope,h.source).advance(expectedKey,bodyPin(1),bodySource(1));false }
        catch(e: IOException) { e.message=="reader or writer busy" }
    }
    fun wrongFdRefused(ctx: Context,key: String): Boolean=withBanks(ctx){ b ->
        var wrong:FdFile?=null
        try {
            b.openNative(key,pin(),RollingBanks.NativeOpen{target->
                requireIo(target.fileName.toString()=="bank1","wrong control target")
                FdFile(target.resolveSibling("bank0")).also{wrong=it}
            }).use{}
            false
        }catch(e:IOException){
            e.message=="native descriptor identity differs" && wrong?.fd?.fileDescriptor?.valid()==false
        }
    }
    fun roll(ctx: Context,key: String,n: Int): RollingBanks.Ticket {
        check(n in 1..2)
        return withBanks(ctx){it.advance(key,bodyPin(n),bodySource(n))}
    }
    // No fake installed detector or unconditional-ready bypass. The actual selected receipt,
    // pin, bank content and HTTP terminal must all agree, even on a cold readiness check.
    @Synchronized fun state(ctx: Context): StudioSpeechFiles.State {
        val s=scope(ctx)
        return try{
            val key=markValue(s,"selected-key")
            val h=held
            val p=if(h!=null){
                requireIo(h.scope==s,"different active scope");current();h.source.binding();h.lease.ticket
            }else QaCleanupTrace.role("readiness") {
                withBanks(ctx){ b -> QaCleanupTrace.afterReadinessAcquired(); b.inspect() }
            }
            requireIo(p.key==key && p.pin.size==QaModelCatalog.SIZE && p.pin.sha==QaModelCatalog.SHA,"not the selected model")
            StudioSpeechFiles.State.VERIFIED
        }catch(e:Exception){StudioSpeechFiles.State.MISSING}
    }
    private class FdFile(path: Path): RollingBanks.NativeFile {
        val fd: ParcelFileDescriptor
        init {
            val raw=try { Os.open(path.toString(),OsConstants.O_RDONLY or OsConstants.O_CLOEXEC or
                OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK,0) }
            catch(e: ErrnoException){throw IOException("fixture open unavailable",e)}
            fd=try { ParcelFileDescriptor.dup(raw) } finally { Os.close(raw) }
        }
        override fun bytes(): InputStream = QaFdInput(fd.fileDescriptor)
        override fun rewind() {
            try { requireIo(Os.lseek(fd.fileDescriptor,0L,OsConstants.SEEK_SET)==0L,"could not rewind held descriptor") }
            catch(e: ErrnoException){throw IOException("fixture rewind unavailable",e)}
        }
        override fun change(): String = try { qualified(Os.fstat(fd.fileDescriptor)) }
            catch(e: ErrnoException){throw IOException("fixture descriptor unavailable",e)}
        override fun close() = fd.close()
    }
    private data class Held(val scope: Scope,val lease: RollingBanks.NativeLease<FdFile>,val stamp: String,val source: QaSqlTerminal) {
        var consumer: Any?=null
    }
    private var held: Held?=null
    private var lastScope: Scope?=null
    @Synchronized fun claim(cache: File,pin: StudioModels.Model): ParcelFileDescriptor {
        check(held==null && pin.name=="whisperseg-ja-asmr.onnx" && pin.bytes==QaModelCatalog.SIZE && pin.sha==QaModelCatalog.SHA)
        val s=scope(cache)
        val key=markValue(s,"selected-key");val sql=QaCleanupTrace.role("native") { authority(s) }
        val lease=try{ banks(s,sql).openNative(key,QaNativeLease.pin(),RollingBanks.NativeOpen { path -> FdFile(path) }) }
            catch(t:Throwable){sql.close();throw t}
        // Retain BOTH cooperating exclusions through actual native-session close. An uncertain
        // descriptor/session close is not permission to release or reacquire the source writer.
        try { held=Held(s,lease,lease.file.change(),sql);lastScope=s }
        catch(t: Throwable){lease.close();sql.close();throw t}
        try {
            current()
            writeMark(s,"claimed", "${Process.myPid()} ${lease.ticket.epoch} ${lease.ticket.key} ${lease.file.fd.fd} ${lease.file.change()}")
            return lease.file.fd
        } catch(t: Throwable) { finish();throw t }
    }
    @Synchronized fun current() {
        val h=checkNotNull(held)
        check(h.lease.file.fd.fileDescriptor.valid() && h.lease.file.change()==h.stamp)
        val bank=File(File(h.scope.root,RollingBanks.DIRECTORY),"bank"+(h.lease.ticket.epoch and 1L))
        check(named(bank.toPath())==h.stamp)
    }
    @Synchronized fun heldFd(): ParcelFileDescriptor = checkNotNull(held).lease.file.fd
    @Synchronized fun heldTicket(): RollingBanks.Ticket = checkNotNull(held).lease.ticket
    @Synchronized fun entering(model: File): Any {
        val h=checkNotNull(held);current();h.source.binding()
        check(h.consumer==null && model.name=="whisperseg-ja-asmr.onnx")
        check(Os.readlink(model.path)=="/proc/self/fd/"+h.lease.file.fd.fd)
        check(qualified(Os.stat(model.path))==h.stamp)
        check(Os.lseek(h.lease.file.fd.fileDescriptor,0L,OsConstants.SEEK_CUR)==0L)
        val token=h.lease.enter()
        h.consumer=token
        writeMark(h.scope,"entering", "${Process.myPid()} ${h.lease.ticket.epoch} ${h.lease.ticket.key} ${h.lease.file.fd.fd} ${h.stamp}")
        return token
    }
    @Synchronized private fun match(token: Any): Held {
        val h=checkNotNull(held);check(h.consumer===token);current();return h
    }
    private fun gate(token: Any,name: String): Held {
        val h=match(token)
        writeMark(h.scope,name,Process.myPid().toString())
        // Deliberately no monitor held while paused: the outside test really races a write
        // against the bank's own lease, not against an artificial Java monitor.
        if(File(h.scope.qa,"gate-close").isFile) waitFor(h.scope,"allow-"+name)
        return match(token)
    }
    fun beforeClose(token: Any) { gate(token,"before-close") }
    fun afterClose(token: Any) {
        val h=gate(token,"after-close")
        synchronized(this) {
            check(match(token)===h)
            h.lease.exited(token)
            h.consumer=null
        }
    }
    @Synchronized fun rejectPrematureClose(): Boolean {
        val h=checkNotNull(held)
        return try { h.lease.close(); false }
        catch(e: IOException) { h.lease.file.fd.fileDescriptor.valid() && h.consumer!=null }
    }
    @Synchronized fun finish() {
        val h=held ?: return
        // No finalizer or forced release: failure to acknowledge a native close keeps the
        // backing-file lease held, even if the outer coroutine has been cancelled.
        h.lease.close()
        check(!h.lease.file.fd.fileDescriptor.valid())
        h.source.close()
        held=null
        writeMark(h.scope,"finished",Process.myPid().toString())
        QaCleanupTrace.afterSourceClosed()
    }
    fun mark(name: String,value: String) {
        val s=synchronized(this){checkNotNull(lastScope)}
        writeMark(s,name,value)
    }
}
