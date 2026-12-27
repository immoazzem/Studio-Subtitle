package com.studiosubtitle

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap

/** Display state is cheap. A receipt is never permission to run inference without rereading the pin. */
internal object StudioSpeechFiles {
    enum class State { VERIFIED, CANDIDATE, UNREADABLE, DAMAGED, MISSING }
    private data class Stamp(val dev: Long, val ino: Long, val mode: Int, val size: Long,
        val mt: Long, val mtn: Long, val ct: Long, val ctn: Long)
    private fun StructStat.stamp() = Stamp(st_dev,st_ino,st_mode,st_size,st_mtim.tv_sec,st_mtim.tv_nsec,st_ctim.tv_sec,st_ctim.tv_nsec)
    private data class Receipt(val stamp: Stamp, val pin: String, val state: State)
    private val receipts = ConcurrentHashMap<String,Receipt>()
    private fun stamp(file: File): Stamp? = try { Os.lstat(file.path).stamp() } catch(e: ErrnoException) {
        if(e.errno == OsConstants.ENOENT) null else throw e
    }
    private fun regular(s: Stamp, pin: StudioModels.Model) = OsConstants.S_ISREG(s.mode) && s.size == pin.bytes
    fun state(dir: File, pin: StudioModels.Model): State {
        val f=File(dir,pin.name); val s=try { stamp(f) } catch(_:ErrnoException){ return State.UNREADABLE }
        if(s==null) return State.MISSING
        if(!regular(s,pin)) return State.DAMAGED
        return receipts[f.absolutePath]?.takeIf{it.stamp==s && it.pin==pin.sha}?.state ?: State.CANDIDATE
    }
    fun checkable(s: State) = s==State.CANDIDATE || s==State.VERIFIED || s==State.UNREADABLE
    fun locations(primary: File, legacy: File, pin: StudioModels.Model) =
        listOf(primary,legacy).distinct().sortedBy { state(it,pin).ordinal }
    fun label(pin: StudioModels.Model): String = when(pin) {
        StudioModels.vad -> "FireRed speech detector"
        StudioModels.whisperSeg -> "WhisperSeg speech detector"
        StudioModels.japaneseAligner -> "Japanese alignment model"
        StudioModels.whisperTimer -> "Whisper Small timing model"
        else -> StudioPreset.entries.firstOrNull{it.model==pin}?.let{it.label+" · "+it.format.substringBefore(" ·")} ?: pin.name
    }
    private class Mismatch(pin: StudioModels.Model): IOException(label(pin)+" failed its installed-file integrity check. " +
        "Your subtitles were kept. Repair the selected models or restore a verified model backup.")
    private fun unreadable(pin: StudioModels.Model) = IOException("Could not finish reading "+label(pin)+
        ". Check local storage and retry transcription. Your subtitles were kept.")
    private fun changed(): Nothing = throw IOException("A speech model changed while in use. Your subtitles were kept. Try transcription again.")
    private fun same(file: File, s: Stamp) = try { stamp(file)==s } catch(_:ErrnoException){ false }
    private fun selectionKey(s: Stamp?) = s?.let {
        listOf(it.dev,it.ino,it.mode,it.size,it.mt,it.mtn,it.ct,it.ctn).joinToString(":")
    } ?: "absent"
    /** Cheap identity for the particular destination displayed in a repair dialog. Never hash
     * weights on the UI thread. An inaccessible destination cannot yield an installable grant. */
    fun repairSelection(file: File): String = try { selectionKey(stamp(file)) } catch (_: ErrnoException) { "unreadable" }
    class Replacement(val token: String?, val stillCurrent: () -> Boolean)
    /** From confirmation to the first worker read the selected name must still identify the
     * reviewed file. Across the subsequent OS transfer, consent follows its content (the OS can
     * re-stamp untouched bytes). Each read is held/stable, with a final identity check before publish. */
    fun replacementSnapshot(file: File, pin: StudioModels.Model, reviewed: String?, check: () -> Unit): Replacement {
        check()
        val first = try { stamp(file) } catch (_: ErrnoException) { throw unreadable(pin) }
        if (reviewed != null && selectionKey(first) != reviewed)
            throw IOException("The installed model changed after the repair dialog opened. It was kept. Review the current file before replacing it.")
        if (first == null) return Replacement(null) { try { stamp(file) == null } catch (_: ErrnoException) { false } }
        if (!OsConstants.S_ISREG(first.mode) || first.size !in 0L..(pin.bytes+64L*1024*1024))
            throw IOException("Cannot safely replace this unusual installed file. It was kept. Move it aside or restore a verified backup.")
        return hold(file, first, pin).use { h ->
            val fp=ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(h.fd.fileDescriptor)).use { input ->
                VerifiedModelCopy.fingerprint(input,first.size.coerceAtLeast(1L),check)
            }
            h.current();check()
            if (fp.bytes != first.size) changed()
            Replacement("content-v1:"+fp.bytes+":"+fp.sha256) { same(file, first) }
        }
    }
    fun replacementToken(file: File, pin: StudioModels.Model, check: () -> Unit) =
        replacementSnapshot(file, pin, null, check).token
    fun published(file: File) { receipts.remove(file.absolutePath) }

    /** Capture a non-link regular staging inode before hashing. This closure may only run after a
     * successful digest and destination authorization. Renaming a replacement path is not allowed. */
    fun stagedPublisher(staged: File, pin: StudioModels.Model): ((File) -> Boolean)? {
        val first = try { stamp(staged) } catch (_: ErrnoException) { null }
        if (first == null || !regular(first,pin)) return null
        return { destination ->
            if (!same(staged,first)) false
            else {
                if (!staged.renameTo(destination)) throw IOException("Could not install the verified model.")
                true
            }
        }
    }

    private class Held(val fd: ParcelFileDescriptor, val named: File, val stamp: Stamp): Closeable {
        fun current() {
            if(!same(named,stamp) || Os.fstat(fd.fileDescriptor).stamp()!=stamp) changed()
        }
        override fun close() = fd.close()
    }
    private fun hold(f: File, first: Stamp, pin: StudioModels.Model): Held {
        val raw=try { Os.open(f.path,OsConstants.O_RDONLY or OsConstants.O_CLOEXEC or OsConstants.O_NONBLOCK or OsConstants.O_NOFOLLOW,0) }
                catch(_:ErrnoException){ throw unreadable(pin) }
        val fd=try { ParcelFileDescriptor.dup(raw) } finally { Os.close(raw) }
        val held=Held(fd,f,first)
        try { held.current();return held } catch(t:Throwable){ held.close();throw t }
    }
    private fun open(dir: File, pin: StudioModels.Model, check: ()->Unit, progress:(Long,Long)->Unit): Held {
        check()
        val f=File(dir,pin.name)
        val first=try { stamp(f) } catch(_:ErrnoException){ throw unreadable(pin) }
        if(first==null || !regular(first,pin)) throw Mismatch(pin)
        val h=hold(f,first,pin);val fd=h.fd
        try {
            try {
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { stream ->
                    VerifiedModelCopy.verify(stream,pin.bytes,pin.sha,check,progress)
                }
            } catch(_:VerifiedModelCopy.VerificationFailure) {
                h.current()
                receipts[f.absolutePath]=Receipt(first,pin.sha,State.DAMAGED)
                throw Mismatch(pin)
            } catch(_:IOException) {
                receipts.remove(f.absolutePath);throw unreadable(pin)
            }
            check();h.current();Os.lseek(fd.fileDescriptor,0,OsConstants.SEEK_SET)
            receipts[f.absolutePath]=Receipt(first,pin.sha,State.VERIFIED)
            return h
        } catch(t:Throwable){ h.close();throw t }
    }
    fun installedForTransfer(dir: File,pin: StudioModels.Model,check:()->Unit): Boolean {
        // Recheck the old bytes on the worker even after a previous mismatch. A backup or another
        // source may already have repaired them; no cached rejection should force a new download.
        return try { open(dir,pin,check){_,_->}.use{}; true } catch(_:Mismatch){ false }
    }
    private var preparedRoot: File? = null
    @Synchronized private fun leaseDir(cache: File): File {
        val root=File(cache,"verified-speech-inputs")
        check(root.mkdirs() || root.isDirectory) { "Could not prepare private speech model access." }
        if(preparedRoot!=root) {
            // Process-death residue: unlink only our private links, never follow a directory symlink.
            root.listFiles().orEmpty().filter { it.name.startsWith("run-") &&
                runCatching{ OsConstants.S_ISDIR(Os.lstat(it.path).st_mode) }.getOrDefault(false) }.forEach(::cleanup)
            preparedRoot=root
        }
        return Files.createTempDirectory(root.toPath(),"run-").toFile()
    }
    private fun cleanup(dir:File) {
        dir.listFiles().orEmpty().forEach { link ->
            if(runCatching{ OsConstants.S_ISLNK(Os.lstat(link.path).st_mode) }.getOrDefault(false)) runCatching{ Files.deleteIfExists(link.toPath()) }
        }
        dir.delete() // A nonempty directory is not recursively deleted.
    }
    /** One full check per distinct selected asset per job, including the second pass and timing.
     * Keep canonical basenames (some native loaders dispatch by name), but every alias points to
     * an owned read-only FD, never back to a replaceable external path. No weights are copied. */
    suspend fun <T> withModels(cache: File, primary: File, legacy: File, pins: List<StudioModels.Model>,
        check:()->Unit, report:(String,Float?)->Unit, use:suspend (File,()->Unit)->T): T {
        val dir=leaseDir(cache);val held=ArrayList<Held>()
        try {
            for(pin in pins.distinctBy { it.name }) {
                require(pin.name==File(pin.name).name && pin.name!="." && pin.name!="..")
                check();val name=label(pin);var failure:IOException?=null;var opened:Held?=null
                for(location in locations(primary,legacy,pin)) {
                    when(state(location,pin)) {
                        State.MISSING -> continue
                        State.DAMAGED -> { if(failure==null) failure=Mismatch(pin);continue }
                        else -> Unit
                    }
                    var last = -1
                    try {
                        opened=open(location,pin,check) { n,total ->
                            val percent=(n*100/total).toInt()
                            if(percent!=last) {last=percent;report("Checking "+name,percent/100f)}
                        }
                        if(location==legacy) report("Using verified legacy copy · "+name,null)
                        break
                    } catch(e:IOException) { if(failure==null || e !is Mismatch) failure=e }
                }
                val h=opened ?: throw (failure ?: IOException("Download "+name+" before transcription. Your subtitles were kept."))
                held+=h
                Os.symlink("/proc/self/fd/"+h.fd.fd,File(dir,pin.name).path)
            }
            val current={ check();held.forEach{it.current()} }
            current()
            return use(dir,current)
        } finally {
            try { cleanup(dir) } finally { held.asReversed().forEach{it.close()} }
        }
    }
}
