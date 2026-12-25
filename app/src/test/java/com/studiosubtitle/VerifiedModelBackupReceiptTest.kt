package com.studiosubtitle

import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class VerifiedModelBackupReceiptTest {
    private val original = ByteArray(131127) { ((it * 7 + 3) % 251).toByte() }
    private val size = original.size.toLong()
    private val sha = MessageDigest.getInstance("SHA-256").digest(original).joinToString("") { "%02x".format(it) }

    @Test fun readsPublishedBytesAndProgressIsMonotoneThroughBothPasses() {
        val staged = ByteArrayOutputStream()
        var finalReads = 0
        val progress = mutableListOf<Long>()
        val name = VerifiedModelBackupReceipt.save(size,sha, { original.inputStream() }, { staged },
            { "final-id-not-temp-id" }, { id ->
                assertEquals("final-id-not-temp-id",id); finalReads++; staged.toByteArray().inputStream()
            }, {}, { copied,total -> assertEquals(2L*size,total); progress.add(copied) })
        assertEquals("final-id-not-temp-id",name)
        assertEquals(1,finalReads)
        assertEquals(0L,progress.first())
        assertTrue(progress.contains(size))
        assertEquals(2L*size,progress.last())
        assertTrue(progress.zipWithNext().all { (a,b) -> b >= a })
    }
    @Test fun wrongShortLongMissingAndUnreadableFinalFileCannotHaveAReceipt() {
        val damaged = listOf(original.copyOf(size.toInt()-1), original.copyOf(size.toInt()+1),
            original.copyOf().also { it[it.lastIndex] = (it.last()+1).toByte() }, null)
        for (result in damaged) {
            assertTrue(runCatching {
                VerifiedModelBackupReceipt.save(size,sha, { original.inputStream() }, { ByteArrayOutputStream() },
                    { "named" }, { result?.inputStream() }, {}, { _,_ -> })
            }.isFailure)
        }
        assertTrue(runCatching {
            VerifiedModelBackupReceipt.save(size,sha,{ original.inputStream() },{ ByteArrayOutputStream() },
                { "named" }, { throw FileNotFoundException() }, {}, { _,_ -> })
        }.isFailure)
    }
    @Test fun invalidSourceIsNeverPublished() {
        var publications = 0
        assertTrue(runCatching {
            VerifiedModelBackupReceipt.save(size,sha,{ original.copyOf(1).inputStream() },{ ByteArrayOutputStream() },
                { ++publications }, { original.inputStream() }, {}, { _,_ -> })
        }.isFailure)
        assertEquals(0,publications)
    }
    @Test fun cancellationDuringDestinationReadCannotAcknowledgeReceipt() {
        var cancel = false
        var readStarted = false
        var reportedComplete = false
        val result = runCatching {
            VerifiedModelBackupReceipt.save(size,sha,{ original.inputStream() },{ ByteArrayOutputStream() },
                { "named" }, { readStarted = true; original.inputStream() }, { if(cancel) throw CancellationException("stop") },
                { copied,total -> if (readStarted && copied > size) cancel = true; if(copied == total) reportedComplete = true })
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertFalse(reportedComplete)
    }
}
