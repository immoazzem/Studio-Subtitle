package com.studiosubtitle

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructStat
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Installed-file state is not engine capability. No model hashing on the main thread or at
 * startup. A receipt only guides the UI; every actual translation rechecks the entire pin. */
internal object StudioInstalledTranslation {
    enum class State { MISSING, UNCHECKED, VERIFIED, DAMAGED }
    private data class Stamp(val dev: Long, val ino: Long, val mode: Int, val size: Long,
        val mtSec: Long, val mtNs: Long, val ctSec: Long, val ctNs: Long)
    private fun StructStat.stamp() = Stamp(st_dev, st_ino, st_mode, st_size,
        st_mtim.tv_sec, st_mtim.tv_nsec, st_ctim.tv_sec, st_ctim.tv_nsec)
    private data class Receipt(val stamp: Stamp, val state: State)
    private val receipts = ConcurrentHashMap<String,Receipt>() // only the current and legacy app file
    private val pin get() = StudioTranslationModel.file
    private fun named(file: File) = Os.lstat(file.path).stamp()
    private fun regular(stamp: Stamp) = OsConstants.S_ISREG(stamp.mode) && stamp.size == pin.bytes
    fun state(file: File): State {
        val stamp = try { named(file) } catch (e: ErrnoException) {
            return if (e.errno == OsConstants.ENOENT) State.MISSING else State.DAMAGED
        }
        if (!regular(stamp)) return State.DAMAGED
        return receipts[file.absolutePath]?.takeIf { it.stamp == stamp }?.state ?: State.UNCHECKED
    }
    fun stateIn(dir: File) = state(File(dir,pin.name))
    fun canCheck(dir: File) = when (stateIn(dir)) {
        State.UNCHECKED, State.VERIFIED -> true
        else -> false
    }
    fun dir(primary: File, legacy: File): File {
        val a = stateIn(primary); val b = stateIn(legacy)
        return when {
            a == State.VERIFIED -> primary
            b == State.VERIFIED -> legacy
            a == State.UNCHECKED -> primary
            b == State.UNCHECKED -> legacy
            a == State.MISSING && b == State.DAMAGED -> legacy
            else -> primary
        }
    }
    fun published(file: File) { receipts.remove(file.absolutePath) }

    private class CheckFailure : IOException("The installed offline translator failed its integrity check. " +
        "Your subtitles were kept. Tap Translate again to check another local copy or replace the model, or restore a verified backup.")
    private fun changed(): Nothing = throw IOException("The offline translator changed while in use. " +
        "Your subtitles were kept. Tap Translate to check the current file again.")
    private fun isStillNamed(file: File, stamp: Stamp): Boolean =
        try { named(file) == stamp } catch (_: ErrnoException) { false }

    /** Borrow a verified, rewound read-only descriptor, not a path the native loader would
     * reopen. App download/restore publish via rename. Never treat a cancelled check or a
     * decoder/ABI error as evidence of a damaged model. */
    fun <T> withVerified(file: File, check: () -> Unit, use: (Int) -> T): T {
        check()
        val raw = try { Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or
            OsConstants.O_CLOEXEC or OsConstants.O_NONBLOCK, 0) } catch (_: ErrnoException) { throw CheckFailure() }
        val held = try { ParcelFileDescriptor.dup(raw) } finally { Os.close(raw) }
        return held.use {
            val first = Os.fstat(held.fileDescriptor).stamp()
            if (!regular(first)) throw CheckFailure()
            try {
                ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(held.fileDescriptor)).use { input ->
                    VerifiedModelCopy.verify(input, pin.bytes, pin.sha, check)
                }
            } catch (_: VerifiedModelCopy.VerificationFailure) {
                if (isStillNamed(file,first)) receipts[file.absolutePath] = Receipt(first,State.DAMAGED)
                throw CheckFailure()
            } catch (_: IOException) {
                // A temporary I/O failure is not proof of different bytes. Don't prescribe
                // a 1.13 GB replacement for a file that can be checked again locally.
                receipts.remove(file.absolutePath)
                throw IOException("Could not finish reading the local translator. Check its storage and tap Translate to retry. Your subtitles were kept.")
            }
            check()
            if (Os.fstat(held.fileDescriptor).stamp() != first || !isStillNamed(file,first)) changed()
            Os.lseek(held.fileDescriptor,0,OsConstants.SEEK_SET)
            receipts[file.absolutePath] = Receipt(first,State.VERIFIED)
            val value = use(held.fd)
            check()
            // If another writer edited this inode, don't publish English based on changed bytes.
            if (Os.fstat(held.fileDescriptor).stamp() != first || !isStillNamed(file,first)) changed()
            value
        }
    }

    /** Only called on the transfer worker. In particular, recover the rename-before-record-
     * cleanup case after process death without discarding a valid install or downloading twice. */
    fun installedForTransfer(dir: File, check: () -> Unit): Boolean = when (stateIn(dir)) {
        State.VERIFIED -> true
        State.UNCHECKED -> try { withVerified(File(dir,pin.name),check) {}; true }
            catch (_: CheckFailure) { false }
        else -> false
    }
}
