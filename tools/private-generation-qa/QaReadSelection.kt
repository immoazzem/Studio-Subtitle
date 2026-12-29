package com.studiosubtitle

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import java.io.Closeable
import java.io.FileDescriptor
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Read without duplicating, repositioning, closing, or resolving the borrowed Android fd.
 * POSIX reports EOF as zero; Java InputStream reports -1 (except empty requests). */
internal class QaFdInput(private val fd: FileDescriptor) : InputStream() {
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (off < 0 || len < 0 || off > b.size-len) throw IndexOutOfBoundsException()
        if (len == 0) return 0
        val n = try { Os.read(fd,b,off,len) } catch (e: ErrnoException) { throw IOException("fixture fd unavailable",e) }
        return if (n == 0) -1 else n
    }
    override fun read(): Int {
        val one=ByteArray(1)
        return if (read(one,0,1) < 0) -1 else one[0].toInt() and 255
    }
}

/** Unlisted logical asset. Its apparent name is the same before/after a pointer switch.
 * Size/digest for the actual opening come only from a registered private generation. */
internal class QaReadSelection(private val ctx: Context, private val job: UUID) {
    companion object {
        val logical = StudioModels.Model("qa-active-input.bin","",24607L,"")
    }
    private var fd: ParcelFileDescriptor? = null
    private var digest: String? = null
    fun <T : Closeable> acquire(opener: PrivateGenerations.Opener<T>): PrivateGenerations.ReadLease<T> =
        OwnedFixturePublication.acquireReader(ctx.noBackupFilesDir.toPath(),job,opener)
    fun bind(held: ParcelFileDescriptor, pin: String) {
        check(fd == null && (pin == OwnedFixturePublication.OLD || pin == OwnedFixturePublication.NEW))
        fd=held;digest=pin
    }
    fun descriptor(): ParcelFileDescriptor = checkNotNull(fd)
    fun pin(): String = checkNotNull(digest)
    fun clear() { fd=null;digest=null }
}
