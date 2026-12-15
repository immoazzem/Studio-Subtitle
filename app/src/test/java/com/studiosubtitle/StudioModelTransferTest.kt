package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StudioModelTransferTest {
    @Test fun clampsAndRepresentsUnknownProgress() {
        assertNull(modelProgress(1, -1))
        assertNull(modelProgress(-1, 100))
        assertEquals(0.25f, modelProgress(25, 100) ?: -1f, 0.0001f)
        assertEquals(1f, modelProgress(120, 100) ?: -1f, 0.0001f)
    }
}
