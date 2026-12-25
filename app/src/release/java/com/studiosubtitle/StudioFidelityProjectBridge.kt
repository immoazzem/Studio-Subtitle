package com.studiosubtitle
import androidx.compose.runtime.Composable
import java.io.File
import org.json.JSONObject

@Suppress("UNUSED_PARAMETER")
@Composable internal fun StudioFidelityProjectAction(enabled: Boolean, result: StudioFidelitySummary?, onRun: ()->Unit) {}
@Suppress("UNUSED_PARAMETER")
internal object StudioFidelityProjectBridge {
    fun preflight(dir: File, check: ()->Unit): Unit = error("Fidelity Tiny QA is debug-only.")
    fun run(dir: File, audio: FloatArray, check: ()->Unit): JSONObject = error("Fidelity Tiny QA is debug-only.")
}
