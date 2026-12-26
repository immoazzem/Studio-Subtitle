package com.studiosubtitle

import java.io.File
import java.io.IOException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Crash inputs are incomplete/failed *private* writes, never changes to the old active files. */
class StudioMediaResultFilesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val root get()=tmp.root
    private val files get()=StudioMediaResultFiles(root)
    private val id="fixture-source"
    private fun put(edited:String, raw:String) = files.publish(id,{ out ->
        out.edited.writeText(edited);out.raw.writeText(raw)
    },{})
    private fun expectIo(action:()->Unit) {
        try { action();fail("Expected an I/O failure") } catch (_:IOException) {}
    }

    @Test fun neverOpensPrivateStagingAsAnOriginalOrCompletedResult() {
        expectIo { files.publish(id,{g -> g.edited.writeText("new");throw IOException("no space for raw")},{}) }
        // New store instance, as after restart; no active pointer exists.
        assertFalse(files.current(id).edited.exists());assertFalse(files.current(id).raw.exists())
        put("retry edit","retry raw")
        assertEquals("retry edit",files.current(id).edited.readText())
        assertEquals("retry raw",files.current(id).raw.readText())
    }
    @Test fun failureBetweenWritesKeepsAlreadyPublishedGenerationIncludingLaterEdits() {
        put("before","raw before")
        val before=files.current(id);before.edited.writeText("manual edit")
        expectIo { files.publish(id,{g ->
            g.edited.writeText("partial second run");throw IOException("raw save failed")
        },{}) }
        assertEquals(before,files.current(id))
        assertEquals("manual edit",files.current(id).edited.readText());assertEquals("raw before",files.current(id).raw.readText())
        put("retry","raw retry")
        assertNotEquals(before,files.current(id));assertEquals("retry",files.current(id).edited.readText())
        assertEquals("raw retry",files.current(id).raw.readText())
    }
    @Test fun stopAtLastCheckpointKeepsLegacyBytesAndRawOnlyFirstResultIsSupported() {
        val prior=files.current(id);prior.edited.writeText("[]");prior.raw.writeText("previous raw only")
        try {
            files.publish(id,{g -> g.edited.writeText("candidate");g.raw.writeText("candidate raw")},{
                throw java.util.concurrent.CancellationException("stopped")
            })
            fail("Cancellation was ignored")
        } catch (_:java.util.concurrent.CancellationException) {}
        assertEquals(prior,files.current(id));assertEquals("[]",prior.edited.readText());assertEquals("previous raw only",prior.raw.readText())
        // A raw-only result is valid: the edited file contains a serialized empty cue list.
        put("[]","timed original");assertEquals("[]",files.current(id).edited.readText())
        assertEquals("timed original",files.current(id).raw.readText())
    }
    @Test fun markerNeverFallsBackToOldFlatTracksIfTheCommittedPairIsDamaged() {
        val legacy=files.current(id);legacy.edited.writeText("old edit");legacy.raw.writeText("old raw")
        put("fresh","raw")
        assertTrue(files.current(id).raw.delete())
        expectIo{files.current(id)}
        expectIo{put("another","another raw")}
        assertEquals("old edit",legacy.edited.readText());assertEquals("old raw",legacy.raw.readText())
    }
    @Test fun olderAndroidEditBackupCanStillBeRecoveredByAtomicFile() {
        put("current edit","current raw")
        val active=files.current(id)
        assertTrue(active.edited.renameTo(File(active.edited.path+".bak")))
        val selected=files.current(id)
        assertEquals(active,selected);assertTrue(selected.hasEdited())
    }
    @Test fun retriesReuseTwoPrivateSlotsAndDoNotTouchAnotherSource() {
        val another=files.current("other");another.edited.writeText("other edit");another.raw.writeText("other raw")
        val parents=mutableSetOf<File>()
        repeat(7) { i -> put("edit "+i,"raw "+i);val published=files.current(id)
            parents.add(published.edited.parentFile!!);assertEquals("edit "+i,published.edited.readText())
            assertEquals("raw "+i,published.raw.readText()) }
        assertEquals(2,parents.size);assertEquals("other edit",another.edited.readText());assertEquals("other raw",another.raw.readText())
    }
}
