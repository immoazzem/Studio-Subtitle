package com.studiosubtitle

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.util.zip.GZIPInputStream

/** Verify compressed originals and exact raw expansion in independently owned job-private files. */
internal object StudioTinyAsrPacking {
    fun unpack(source: File, output: File, packedBytes: Long, packedSha: String,
               rawBytes: Long, rawSha: String, checkCancelled: () -> Unit) {
        checkCancelled()
        if (!source.isFile || !output.parentFile.isDirectory)
            throw IOException("TinyASR model or private scratch directory is unavailable.")
        // Reserving with CREATE_NEW prevents replacing or deleting an unrelated target.
        val target = output.toPath()
        Files.createFile(target)
        var packed: java.nio.file.Path? = null
        var complete = false
        try {
            val copy = Files.createTempFile(output.parentFile.toPath(), ".studio-packed-", ".part")
            packed = copy
            source.inputStream().buffered().use { input ->
                Files.newOutputStream(copy, WRITE, TRUNCATE_EXISTING).buffered().use { staged ->
                    VerifiedModelCopy.copyVerified(input, staged, packedBytes, packedSha, checkCancelled)
                }
            }
            Files.newOutputStream(target, WRITE, TRUNCATE_EXISTING).buffered().use { raw ->
                GZIPInputStream(Files.newInputStream(copy).buffered(), 128 * 1024).use { gzip ->
                    VerifiedModelCopy.copyVerified(gzip, raw, rawBytes, rawSha, checkCancelled)
                }
            }
            checkCancelled()
            complete = true
        } finally {
            try { packed?.let { Files.deleteIfExists(it) } }
            finally { if (!complete) Files.deleteIfExists(target) }
        }
    }
}
