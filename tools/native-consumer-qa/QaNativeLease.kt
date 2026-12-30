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
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions

/** Disposable, independent lineage with a valid, generated ONNX detector. Unlike the earlier
 * terminal SQLite fixture, its immutable seed really is model-consumable. No user model,
 * replacement installer, remote origin, or automatic recovery is involved. */
internal object QaNativeLease {
    private const val TERMINAL = "qa-native-terminal"
    private const val ASSET = "qa-native-terminal.onnx"
    private const val MAX = 98333L
    private const val GATE_TIMEOUT_MS = 90000L
    private val ro = PosixFilePermissions.fromString("r--------")
    private val rw = PosixFilePermissions.fromString("rw-------")
    private data class Scope(val root: File, val cache: File) {
        val original get() = File(root, TERMINAL)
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
    private fun inspectSeed(s: Scope): Pair<String,ByteArray> {
        val path=s.original.toPath()
        requireIo(Files.getPosixFilePermissions(path,NOFOLLOW_LINKS)==ro,"seed is not immutable fixture")
        val before=QualifiedCreation.stable(path)
        val stamp=named(path)
        val seed=FdFile(path).use { fd ->
            requireIo(fd.change()==stamp,"seed descriptor changed")
            val bytes=ByteArray(QaModelCatalog.SIZE.toInt())
            val stream=fd.bytes()
            var pos=0
            while(pos<bytes.size) {
                val n=stream.read(bytes,pos,bytes.size-pos)
                requireIo(n>0,"incomplete ONNX seed");pos+=n
            }
            requireIo(stream.read()==-1 && fd.change()==stamp,"seed extent or identity changed")
            bytes
        }
        requireIo(seed.size.toLong()==QaModelCatalog.SIZE && RollingBanks.digest(seed)==QaModelCatalog.SHA,
            "original ONNX seed does not match independently generated catalog pin")
        requireIo(QualifiedCreation.stable(path)==before && named(path)==stamp &&
            Files.getPosixFilePermissions(path,NOFOLLOW_LINKS)==ro,"seed changed while reading")
        return Pair(RollingBanks.digest(("QA-ONNX-SEED-1\n$before\n$stamp\n${QaModelCatalog.SIZE}\n${QaModelCatalog.SHA}\n").toByteArray(Charsets.US_ASCII)),seed)
    }
    private fun banks(s: Scope): RollingBanks = RollingBanks(s.root.toPath(),MAX,object: RollingBanks.Evidence {
        override fun origin(): String = inspectSeed(s).first
        override fun stable(p: Path): String = QualifiedCreation.stable(p)
        override fun change(p: Path): String = named(p)
    })
    fun banks(ctx: Context): RollingBanks = banks(scope(ctx))
    private fun body(n: Int): ByteArray {
        check(n in 0..2)
        return ByteArray(257+n*173) { ((it*31+n*53+(it ushr 3)) and 255).toByte() }
    }
    private fun bodyPin(n: Int): RollingBanks.Pin = body(n).let { RollingBanks.Pin(it.size.toLong(),RollingBanks.digest(it)) }
    private fun bodySource(n: Int): RollingBanks.Source = RollingBanks.Source { ByteArrayInputStream(body(n)) }
    fun enroll(ctx: Context): RollingBanks.Ticket {
        val s=scope(ctx)
        requireIo(QaModelCatalog.SIZE in 129L..4096L,"unexpected fixture cap")
        requireIo(!Files.exists(s.original.toPath(),NOFOLLOW_LINKS) &&
            !Files.exists(File(s.root,RollingBanks.DIRECTORY).toPath(),NOFOLLOW_LINKS) &&
            !Files.exists(File(s.root,RollingBanks.ENROLLMENT).toPath(),NOFOLLOW_LINKS),"never enroll over existing lineage")
        val bytes=ctx.assets.open(ASSET).use{it.readBytes()}
        requireIo(bytes.size.toLong()==QaModelCatalog.SIZE && RollingBanks.digest(bytes)==QaModelCatalog.SHA,"bad staged ONNX asset")
        val path=s.original.toPath()
        FileChannel.open(path,setOf<java.nio.file.OpenOption>(CREATE_NEW,WRITE,NOFOLLOW_LINKS),PosixFilePermissions.asFileAttribute(rw)).use { fd ->
            val b=ByteBuffer.wrap(bytes)
            while(b.hasRemaining()) requireIo(fd.write(b)>0,"short seed write")
            Files.setPosixFilePermissions(path,ro)
            fd.force(true)
        }
        FileChannel.open(s.root.toPath(),READ,NOFOLLOW_LINKS).use{it.force(true)}
        inspectSeed(s)
        return banks(s).fresh(bodyPin(0),bodySource(0))
    }
    private fun writeMark(s: Scope,name: String,value: String) {
        check(name.matches(Regex("[a-z0-9-]{1,80}")))
        check(s.qa.mkdirs() || s.qa.isDirectory)
        val file=AtomicFile(File(s.qa,name))
        val stream=file.startWrite()
        try { stream.write((value+"\n").toByteArray(Charsets.US_ASCII));file.finishWrite(stream) }
        catch(t: Throwable){file.failWrite(stream);throw t}
    }
    private fun markValue(s: Scope, name: String): String = File(s.qa,name).readText(Charsets.US_ASCII).trim()
    private fun waitFor(s: Scope, name: String) {
        val end=SystemClock.elapsedRealtime()+GATE_TIMEOUT_MS
        while(!File(s.qa,name).isFile) {
            if(SystemClock.elapsedRealtime()>=end) throw IOException("fixture gate timed out: "+name)
            SystemClock.sleep(20)
        }
    }
    private fun terminal(s: Scope, interrupt: Boolean): RollingBanks.Terminal {
        val seed=inspectSeed(s)
        return object: RollingBanks.Terminal {
            private var passes=0
            override fun binding(): String {
                val again=inspectSeed(s)
                requireIo(again.first==seed.first && again.second.contentEquals(seed.second),"immutable source changed")
                return seed.first
            }
            override fun open(): InputStream {
                binding()
                val source=ByteArrayInputStream(seed.second)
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
        val s=scope(ctx); val first=enroll(ctx)
        banks(s).advanceTerminal(first.key,pin(),terminal(s,true))
        throw IOException("dirty writer should have been killed")
    }
    fun select(ctx: Context,key: String) {
        check(key.matches(Regex("[0-9a-f]{64}")))
        writeMark(scope(ctx),"selected-key",key)
    }
    fun retry(ctx: Context): RollingBanks.Ticket {
        val s=scope(ctx);val b=banks(s)
        val retried=b.retry(b.pending(),pin(),terminal(s,false))
        select(ctx,retried.key)
        return retried
    }
    fun writerRefused(ctx: Context,expectedKey: String): Boolean = try {
        banks(ctx).advance(expectedKey,bodyPin(1),bodySource(1));false
    } catch(e: IOException) { e.message=="reader or writer busy" }
    fun roll(ctx: Context,key: String,n: Int): RollingBanks.Ticket {
        check(n in 1..2)
        return banks(ctx).advance(key,bodyPin(n),bodySource(n))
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
    private data class Held(val scope: Scope,val lease: RollingBanks.NativeLease<FdFile>,val stamp: String) {
        var consumer: Any?=null
    }
    private var held: Held?=null
    private var lastScope: Scope?=null
    @Synchronized fun claim(cache: File,pin: StudioModels.Model): ParcelFileDescriptor {
        check(held==null && pin.name=="whisperseg-ja-asmr.onnx" && pin.bytes==QaModelCatalog.SIZE && pin.sha==QaModelCatalog.SHA)
        val s=scope(cache)
        val lease=banks(s).openNative(markValue(s,"selected-key"),QaNativeLease.pin(),RollingBanks.NativeOpen { path -> FdFile(path) })
        // No user code or hook sees the native path before the shared bank lock is held,
        // verification of that descriptor is complete and its read position is rewound.
        try { held=Held(s,lease,lease.file.change());lastScope=s }
        catch(t: Throwable){lease.close();throw t}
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
        val h=checkNotNull(held);current()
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
        held=null
        writeMark(h.scope,"finished",Process.myPid().toString())
    }
    fun mark(name: String,value: String) {
        val s=synchronized(this){checkNotNull(lastScope)}
        writeMark(s,name,value)
    }
}
