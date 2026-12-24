package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioFasterQaHistoryTest {
    private val id="1".repeat(64)
    private fun window(ids:List<Int>,deferred:List<Int>,bytes:ByteArray)=StudioFasterQaHistory.Window(ids,deferred,Base64.getEncoder().encodeToString(bytes))
    private fun report(phase:StudioFasterQaHistory.Phase=StudioFasterQaHistory.Phase.RAW_CAPTURED)=
        StudioFasterQaHistory.Report(id,16000,phase,listOf(window(listOf(50364,10,21),listOf(21),"庭先".toByteArray())),"庭")
    @Test fun rawBytesAndDeferredIdsRemainSeparateFromCommittedJapanese(){
        val r=report()
        val parsed=StudioFasterQaHistory.decode(StudioFasterQaHistory.encode(r))
        assertEquals(r,parsed)
        assertTrue(parsed.rawDisplay.contains("庭先"))
        assertEquals(listOf(21),parsed.windows.single().deferredIds)
        assertEquals("庭",parsed.committedJapanese)
        assertTrue(parsed.statusText.contains("No subtitles"))
        val malformed=r.copy(windows=listOf(window(listOf(10),emptyList(),byteArrayOf(0xe3.toByte()))))
        val copy=StudioFasterQaHistory.decode(StudioFasterQaHistory.encode(malformed))
        assertEquals(malformed,copy)
        assertTrue(copy.rawDisplay.contains("incomplete UTF-8"))
        assertFalse(copy.rawDisplay.contains("�"))
    }
    @Test fun cancelledCheckpointNeverReplacesPriorRawDiagnostic(){
        val root=Files.createTempDirectory("faster-history-test").toFile()
        try{
            val first=report()
            val gate=StudioFasterQaHistory.CommitGate()
            StudioFasterQaHistory.publish(root,first,gate){}
            assertEquals(first,StudioFasterQaHistory.load(root,id))
            val file=StudioFasterQaHistory.file(root,id)
            val before=file.readBytes()
            gate.cancel()
            try{StudioFasterQaHistory.publish(root,report(StudioFasterQaHistory.Phase.DEFERRED_RAW_TEXT),gate){};fail("cancelled publish")}
            catch(_:CancellationException){}
            assertArrayEquals(before,file.readBytes())
            val second=StudioFasterQaHistory.CommitGate()
            try{StudioFasterQaHistory.publish(root,report(StudioFasterQaHistory.Phase.UNSAFE_TIMELINE),second){throw CancellationException("stop")};fail("cancel ignored")}
            catch(_:CancellationException){}
            assertArrayEquals(before,file.readBytes())
            val final=report(StudioFasterQaHistory.Phase.MISSING_JAPANESE_MERGE_PHASES).let{it.copy(windows=it.windows.map{w->w.copy(deferredIds=emptyList())})}
            StudioFasterQaHistory.publish(root,final,StudioFasterQaHistory.CommitGate()){}
            assertEquals(final,StudioFasterQaHistory.load(root,id))
            assertEquals(listOf(file.name),root.list()!!.toList())
            assertTrue(root.list()!!.none{it.endsWith(".srt")||it.endsWith(".cues")})
        }finally{root.deleteRecursively()}
    }
    @Test fun invalidRecordOrProjectPathIsRejected(){
        fun invalid(body:()->Unit){try{body();fail("Invalid QA record accepted")}catch(_:IllegalArgumentException){}}
        invalid{StudioFasterQaHistory.encode(report().copy(projectId="../unsafe"))}
        invalid{StudioFasterQaHistory.encode(report().copy(sourceSamples=1920001))}
        invalid{StudioFasterQaHistory.encode(report().copy(windows=listOf(window(listOf(51865),emptyList(),byteArrayOf()))))}
        invalid{StudioFasterQaHistory.decode("bad record".toByteArray())}
    }
}
