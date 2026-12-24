package com.studiosubtitle
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
class StudioFidelityFireRedOrtTest {
    @Test fun exactCandidateModelShaAndBoundedFiniteFeatureGeometryRequiredBeforeInference(){
        val root=Files.createTempDirectory("firered-qa-contract").toFile()
        try{
            val file=File(root,"model.onnx").apply{writeBytes(byteArrayOf(1,2,3))}
            val wrong="0".repeat(64)
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedOrt.verifiedBytes(file,wrong)}
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedOrt.infer(file,wrong,FloatArray(80),1)}
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedOrt.infer(file,wrong,FloatArray(159),2)}
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedOrt.infer(file,wrong,FloatArray(160){Float.NaN},2)}
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedOrt.infer(file,wrong,FloatArray(160),2)}
        }finally{root.deleteRecursively()}
    }
}
