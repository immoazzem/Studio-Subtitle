package com.studiosubtitle

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import java.nio.FloatBuffer
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Private diagnostic, synthetic scalar only; this is not large-v2 or a transcription test. */
@RunWith(AndroidJUnit4::class)
class FidelityExternalOffsetTest {
    @Test fun verifiedRelativeSidecarBeyondTwoGiB() {
        val ins=InstrumentationRegistry.getInstrumentation()
        val root=Files.createTempDirectory(ins.targetContext.cacheDir.toPath(),"qa-ext-").toFile()
        try {
            val src=File(root,"source").also { require(it.mkdir()) }
            val cache=File(root,"private-cache").also { require(it.mkdir()) }
            val offset=(1L shl 31)+4096L
            val testAssets=ins.context.assets
            val names=listOf("probe.onnx","weights.data")
            val specs=testAssets.open("external-test/probe.expected").bufferedReader().use{r->
                r.readLines().mapIndexed{i,line->
                    val fields=line.split(" ");FidelityBundleStage.Asset(names[i],fields[0].toLong(),fields[1])
                }
            }
            testAssets.open("external-test/probe.onnx").use { input->File(src,"probe.onnx").outputStream().use{input.copyTo(it)} }
            val weights=File(src,"weights.data")
            RandomAccessFile(weights,"rw").use{ it.seek(offset);it.write(byteArrayOf(0,0,0xa0.toByte(),0x40)) }
            assertEquals(offset+4,weights.length())
            val result=FidelityBundleStage.withVerified(src,cache,specs,{},File::getUsableSpace){staged->
                val privateWeights=File(staged,"weights.data")
                assertEquals(offset+4,privateWeights.length())
                // Replacing source bytes cannot affect the staged pair the same ORT API opens.
                RandomAccessFile(weights,"rw").use{it.seek(offset);it.writeInt(0)}
                val env=OrtEnvironment.getEnvironment()
                OrtSession.SessionOptions().use { o->
                    o.setIntraOpNumThreads(1);o.setInterOpNumThreads(1)
                    env.createSession(File(staged,"probe.onnx").absolutePath,o).use{s->
                        OnnxTensor.createTensor(env,FloatBuffer.wrap(floatArrayOf(2f)),longArrayOf(1)).use{x->
                            s.run(mapOf("x" to x)).use{out->(out[0] as OnnxTensor).floatBuffer.get()}
                        }
                    }
                }
            }
            assertEquals(7f,result,0f)
            assertFalse(File(cache,"fidelity-external-stage-v1/pending").exists())
        } finally { root.deleteRecursively() }
    }
}
