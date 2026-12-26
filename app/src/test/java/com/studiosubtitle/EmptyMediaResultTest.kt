package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class EmptyMediaResultTest {
    @Test fun freshSilenceIsRetryableRatherThanPublishingEmptyFiles() {
        val problem = studioEmptyMediaProblem(hasRaw = false, hasSavedResult = false)
        assertNotNull(problem); assertFalse(problem!!.contains("were kept"))
    }
    @Test fun savedRerunWithNoRawOrCleanOutputCannotPublish() {
        val problem = studioEmptyMediaProblem(hasRaw = false, hasSavedResult = true)
        assertTrue(problem.orEmpty().contains("Your saved subtitles were kept"))
    }
    @Test fun cleanupRejectingAllCandidatesCannotReplaceASavedResult() {
        val problem = studioEmptyMediaProblem(hasRaw = true, hasSavedResult = true)
        assertTrue(problem.orEmpty().contains("after cleanup"))
        assertTrue(problem.orEmpty().contains("Your saved subtitles were kept"))
    }
    @Test fun freshRawOnlyResultRemainsAvailableForExport() {
        assertNull(studioEmptyMediaProblem(hasRaw = true, hasSavedResult = false))
    }
}
