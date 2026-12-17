package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioClassicCleanedExportTest {
    @Test fun buildsSeparateJapaneseSrtFromRawWithoutEditingInput() {
        val raw = listOf(Cue(1000, 2500, "雨が降っています。"), Cue(2500, 2900, "…"),
            Cue(4000, 6000, "明日は晴れるかな。"))
        val source = raw.toList()
        val filtered = StudioClassicCleanedExport.prepare(raw, { it })!!
        assertEquals("srt", filtered.extension)
        assertEquals(source, raw)
        assertEquals(listOf(source[0], source[2]), StudioSrtImport.parse(filtered.body.toByteArray()))
    }

    @Test fun allRemovedProducesNoFile() {
        assertNull(StudioClassicCleanedExport.prepare(listOf(Cue(1000, 2500, "…")), { it }))
    }

    @Test fun preparationHonorsCancellationBeforePublishing() {
        var calls = 0
        val attempt = runCatching {
            StudioClassicCleanedExport.prepare(List(100) { Cue(1000L * it, 1000L * it + 800, "お茶をいれます") }, { it }) {
                if (++calls == 4) throw java.util.concurrent.CancellationException("test")
            }
        }
        assertTrue(attempt.exceptionOrNull() is java.util.concurrent.CancellationException)
    }
}
