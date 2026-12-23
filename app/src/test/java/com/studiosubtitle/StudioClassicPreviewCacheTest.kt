package com.studiosubtitle

import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

class StudioClassicPreviewCacheTest {
    private val bytes = "abc".toByteArray()
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun spec(name: String = "fixture-revision") = StudioClassicPreviewAssets.BundleSpec(name, "Fixture",
        listOf(StudioClassicPreviewAssets.DownloadAsset("model.bin", bytes.size.toLong(), sha(bytes), "https://huggingface.co/fixture")))
    private fun root(app:File)=File(app,"classic-preview-models")
    private fun noStage(app:File)=assertTrue(root(app).listFiles().orEmpty().none{it.name.startsWith(".partial-")})
    private fun temp(work:(File)->Unit) { val dir=Files.createTempDirectory("studio-cache-qa-").toFile();try{work(dir)}finally{dir.deleteRecursively()} }
    private fun stream(data:ByteArray) : (StudioClassicPreviewAssets.DownloadAsset,(InputStream)->Unit)->Unit =
        { _, consume -> ByteArrayInputStream(data).use(consume) }

    @Test fun separateRevisionIdentityAndVerifiedCacheHit() = temp { app ->
        assertNotEquals(StudioClassicPreviewAssets.tiny.directoryName,StudioClassicPreviewAssets.balanced.directoryName)
        assertNotEquals(StudioClassicPreviewAssets.tiny.assets.first{it.name=="model.bin"}.sha256,
            StudioClassicPreviewAssets.balanced.assets.first{it.name=="model.bin"}.sha256)
        val p=mutableListOf<Float>()
        val a=StudioClassicPreviewAssets.prepareBundle(app,spec("tiny-fixture"),{}, {p.add(it)},stream(bytes))
        val b=StudioClassicPreviewAssets.prepareBundle(app,spec("balanced-fixture"),{}, {},stream(bytes))
        assertNotEquals(a,b)
        assertArrayEquals(bytes,File(a,"model.bin").readBytes())
        assertArrayEquals(bytes,File(b,"model.bin").readBytes())
        assertEquals(0f,p.first());assertEquals(1f,p.last());assertTrue(p.zipWithNext().all{(x,y)->x<=y})
        val hit=StudioClassicPreviewAssets.prepareBundle(app,spec("tiny-fixture"),{}, {},{_,_->error("cache hit opened network")})
        assertEquals(a,hit);noStage(app)
    }

    @Test fun corruptCacheSurvivesFailedRetryThenValidStageReplacesIt() = temp { app ->
        val destination=File(root(app),spec().directoryName);assertTrue(destination.mkdirs())
        val file=File(destination,"model.bin");file.writeText("bad")
        for ((b,problem) in listOf("ab".toByteArray() to VerifiedModelCopy.Problem.TRUNCATED, "abcd".toByteArray() to VerifiedModelCopy.Problem.OVERRUN, "abd".toByteArray() to VerifiedModelCopy.Problem.DIGEST_MISMATCH)) {
            val e=assertThrows(VerifiedModelCopy.VerificationFailure::class.java) {
                StudioClassicPreviewAssets.prepareBundle(app,spec(),{}, {},stream(b))
            }
            assertEquals(problem,e.problem); assertEquals("bad",file.readText()); noStage(app)
        }
        assertEquals(destination,StudioClassicPreviewAssets.prepareBundle(app,spec(),{}, {},stream(bytes)))
        assertEquals("abc",file.readText());noStage(app)
    }

    @Test fun cancellationAfterStagingPreventsPublish() = temp { app ->
        var cancelled=false
        assertThrows(CancellationException::class.java){
            StudioClassicPreviewAssets.prepareBundle(app,spec(),{if(cancelled)throw CancellationException()}, {},
                {_, consume -> ByteArrayInputStream(bytes).use(consume);cancelled=true})
        }
        assertFalse(File(root(app),spec().directoryName).exists());noStage(app)
    }

    @Test fun concurrentSameRevisionKeepsWinnerFileRatherThanReplacing() = temp { app ->
        val firstReady=CountDownLatch(1);val secondReady=CountDownLatch(1);val allowSecondPublish=CountDownLatch(1)
        val executor=Executors.newFixedThreadPool(2)
        try {
            val first=executor.submit<File>{
                StudioClassicPreviewAssets.prepareBundle(app,spec(),{}, {},{_, consume ->
                    firstReady.countDown(); assertTrue(secondReady.await(10,TimeUnit.SECONDS)); ByteArrayInputStream(bytes).use(consume)
                })
            }
            assertTrue(firstReady.await(10,TimeUnit.SECONDS))
            val second=executor.submit<File>{
                StudioClassicPreviewAssets.prepareBundle(app,spec(),{}, {},{_, consume ->
                    secondReady.countDown(); ByteArrayInputStream(bytes).use(consume); assertTrue(allowSecondPublish.await(10,TimeUnit.SECONDS))
                })
            }
            val winner=first.get(10,TimeUnit.SECONDS);val path=File(winner,"model.bin").toPath()
            val key=Files.readAttributes(path,BasicFileAttributes::class.java).fileKey()
            assertNotNull(key)
            allowSecondPublish.countDown()
            assertEquals(winner,second.get(10,TimeUnit.SECONDS))
            assertEquals(key,Files.readAttributes(path,BasicFileAttributes::class.java).fileKey())
            assertArrayEquals(bytes,File(winner,"model.bin").readBytes());noStage(app)
        } finally {allowSecondPublish.countDown();executor.shutdownNow()}
    }

    @Test fun invalidRevisionPathRejectedBeforeAnyStream() = temp { app ->
        assertThrows(IllegalArgumentException::class.java){
            StudioClassicPreviewAssets.prepareBundle(app,spec("../escape"),{}, {},{_,_->error("unsafe spec opened stream")})
        }
        assertFalse(root(app).exists())
    }
}
