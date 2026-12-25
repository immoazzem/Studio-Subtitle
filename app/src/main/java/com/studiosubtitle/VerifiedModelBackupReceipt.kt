package com.studiosubtitle

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Report success only after the provider's *published* handle has returned the pinned bytes. */
internal object VerifiedModelBackupReceipt {
    fun <T> save(
        bytes: Long, sha: String, readInstalled: () -> InputStream, writeStaged: () -> OutputStream,
        publish: () -> T, readPublished: (T) -> InputStream?, checkCancelled: () -> Unit,
        progress: (Long, Long) -> Unit,
    ): T {
        require(bytes in 1..(Long.MAX_VALUE / 2))
        val total = bytes * 2
        checkCancelled()
        readInstalled().buffered().use { input ->
            writeStaged().buffered().use { output ->
                VerifiedModelCopy.copyVerified(input,output,bytes,sha,checkCancelled) { copied,_ -> progress(copied,total) }
            }
        }
        checkCancelled()
        val saved = publish()
        checkCancelled()
        try {
            val reopened = readPublished(saved) ?: throw IOException("No stream for the published document.")
            reopened.buffered().use { input ->
                VerifiedModelCopy.verify(input,bytes,sha,checkCancelled) { checked,_ -> progress(bytes+checked,total) }
            }
        } catch (e: IOException) {
            throw IllegalStateException("The saved backup could not be verified. Keep the installed model and retry in another folder.",e)
        } catch (e: SecurityException) {
            throw IllegalStateException("Android would not let Studio check the saved backup. Keep the installed model and try another folder.",e)
        }
        checkCancelled()
        return saved
    }
}
