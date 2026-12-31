package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioModelBackupCatalogTest {
    @Test fun catalogAcceptsOnlyPinnedModelsWithUniqueFileNames() {
        val catalog = studioBackupCatalog()
        assertTrue(catalog.containsAll(StudioPreset.allFiles))
        assertTrue(catalog.contains(StudioTranslationModel.file))
        assertTrue(catalog.contains(StudioModels.vad))
        assertTrue(catalog.contains(StudioModels.japaneseAligner))
        assertEquals(1, catalog.count { it == StudioModels.whisperTimer })
        assertEquals(1, catalog.count { it == StudioTinyAsrModels.japanese })
        assertEquals(1, catalog.count { it == StudioTinyAsrModels.vad })
        assertTrue(catalog.none { it.name == "ja.tzf" || it.name == "silero_vad.onnx" })
        assertEquals(catalog.size, catalog.distinctBy { it.name.lowercase() }.size)
        catalog.forEach {
            assertTrue(it.bytes > 0)
            assertTrue(it.sha.matches(Regex("[0-9a-f]{64}")))
            assertFalse(it.name.contains('/'))
        }
    }
}
