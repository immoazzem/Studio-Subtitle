package com.studiosubtitle

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioStableSileroAssetsTest {
    @Test fun wrongOrInterruptedSecondDetectorNeverPublishesOrReplacesExisting(){
        val root=Files.createTempDirectory("stable-silero-stage").toFile()
        try{
            val dest=StudioStableSileroAssets.destination(root)
            assertTrue(dest.parentFile!!.mkdirs());dest.writeBytes(byteArrayOf(7,8,9))
            try{
                StudioStableSileroAssets.prepareWith(root,{},{}){
                    read->ByteArrayInputStream(ByteArray(30)).use(read)
                }
                fail("truncated detector accepted")
            }catch(_:VerifiedModelCopy.VerificationFailure){}
            assertArrayEquals(byteArrayOf(7,8,9),dest.readBytes())
            assertEquals(listOf(dest.name),dest.parentFile!!.list()!!.toList())
            var called=false
            try{StudioStableSileroAssets.prepareWith(root,{throw CancellationException("stop")},{}){called=true};fail("cancel ignored")}
            catch(_:CancellationException){}
            assertFalse(called)
            assertNotEquals(StudioClassicSileroAssets.bytes,StudioStableSileroAssets.bytes)
            assertEquals(StudioStableSileroOrt.MODEL_BYTES.toLong(),StudioStableSileroAssets.bytes)
        }finally{root.deleteRecursively()}
    }

    @Test fun exactCandidateCanBeReusedWhenHostFixtureProvided(){
        val path=System.getProperty("studio.stable.small.model.fixture")
        org.junit.Assume.assumeTrue("Exact pinned detector fixture not supplied", path != null)
        val file=File(requireNotNull(path))
        val root=Files.createTempDirectory("stable-silero-verified").toFile()
        try{
            val dest=StudioStableSileroAssets.prepareWith(root,{},{}){
                accept->file.inputStream().use(accept)
            }
            assertArrayEquals(file.readBytes(),dest.readBytes())
            val reused=StudioStableSileroAssets.prepareWith(root,{},{}){
                fail("existing exact stable detector should not redownload")
            }
            assertEquals(dest,reused)
        }finally{root.deleteRecursively()}
    }
}
