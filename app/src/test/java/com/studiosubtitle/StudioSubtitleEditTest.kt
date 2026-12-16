package com.studiosubtitle

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class StudioSubtitleEditTest {
    private val existing = listOf(Cue(100, 200, "元の文"), Cue(180, 300, "次の文"))

    @Test fun returnsVerifiedSnapshotWithExactTimingsAndUnchangedNeighbor() {
        var committed: List<Cue>? = null
        val result = saveStudioSubtitleEdit(existing, 0, existing[0], "  新しい\n文  ") { committed = it }
        assertEquals(listOf(Cue(100, 200, "  新しい\n文  "), existing[1]), committed)
        assertSame(committed, result)
        assertEquals("元の文", existing[0].text)
    }

    @Test fun writeFailureCannotReturnAnAcknowledgedSnapshotAndRetryWorks() {
        val failure = IOException("rename failed")
        assertSame(failure, assertThrows(IOException::class.java) {
            saveStudioSubtitleEdit(existing, 0, existing[0], "編集") { throw failure }
        })
        assertEquals("元の文", existing[0].text)
        assertEquals("編集", saveStudioSubtitleEdit(existing, 0, existing[0], "編集") { }[0].text)
    }

    @Test fun staleOrInvalidEditCannotWrite() {
        assertThrows(StudioSubtitleEditRejected::class.java) {
            saveStudioSubtitleEdit(existing, 0, existing[0].copy(text = "Old"), "New") { fail("stale write") }
        }
        assertThrows(StudioSubtitleEditRejected::class.java) {
            saveStudioSubtitleEdit(existing, 1, existing[1], "あ".repeat(1366)) { fail("oversized write") }
        }
    }
}
