package com.studiosubtitle

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class StudioSubtitleEditTest {
    private val existing = listOf(Cue(100, 200, "元の文", "009"), Cue(80, 300, "次の文", "2"))

    @Test fun returnsVerifiedSnapshotWithExactTimingsAndUnchangedNeighbor() {
        val next = proposeStudioSubtitleEdit(existing, 0, existing[0], "  新しい\n文  ")
        var committed: List<Cue>? = null
        assertTrue(commitStudioEditIfCurrent(existing, existing, next) { committed = it })
        assertEquals(listOf(existing[0].copy(text = "  新しい\n文  "), existing[1]), committed)
        assertSame(next, committed)
        assertEquals("元の文", existing[0].text)
    }

    @Test fun writeFailureCannotReturnAnAcknowledgedSnapshotAndRetryWorks() {
        val next = proposeStudioSubtitleEdit(existing, 0, existing[0], "編集")
        val failure = IOException("rename failed")
        assertSame(failure, assertThrows(IOException::class.java) {
            commitStudioEditIfCurrent(existing, existing, next) { throw failure }
        })
        assertEquals("元の文", existing[0].text)
        var wrote: List<Cue>? = null
        assertTrue(commitStudioEditIfCurrent(existing, existing, next) { wrote = it })
        assertEquals("編集", wrote?.get(0)?.text)
    }

    @Test fun staleOrInvalidEditCannotWrite() {
        assertThrows(StudioSubtitleEditRejected::class.java) {
            proposeStudioSubtitleEdit(existing, 0, existing[0].copy(text = "Old"), "New")
        }
        assertThrows(StudioSubtitleEditRejected::class.java) {
            proposeStudioSubtitleEdit(existing, 1, existing[1], "あ".repeat(1366))
        }
    }

    @Test fun unrelatedNewerRowsAreNotOverwrittenAndAcknowledgedTargetsAreNotRewritten() {
        val next = proposeStudioSubtitleEdit(existing, 0, existing[0], "新しい文")
        val newer = listOf(existing[0], existing[1].copy(text = "他の文"))
        assertFalse(commitStudioEditIfCurrent(newer, existing, next) { fail("Stale proposal wrote") })
        assertTrue(commitStudioEditIfCurrent(next, existing, next) { fail("Already confirmed target wrote twice") })
    }
}
