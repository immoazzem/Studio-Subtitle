package com.studiosubtitle

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun StudioFidelityProjectAction(enabled: Boolean, result: StudioFidelitySummary?, onRun: ()->Unit) {
    Column {
        OutlinedButton(onClick = onRun, enabled = enabled) { Text("Run Fidelity Tiny diagnostic") }
        Text("Debug only · Aggressive · 2-minute limit. Uses separately supplied models; keeps all subtitle tracks.")
        result?.let { Text(it.status); if (it.preview.isNotEmpty()) Text(it.preview) }
    }
}
internal object StudioFidelityProjectBridge {
    val names = listOf("encoder.onnx", "decoder.onnx", "alignment.onnx", "multilingual.tiktoken", "cmvn.ark", "firered-offline.onnx")
    fun preflight(dir: File, check: () -> Unit) {
        check()
        val safe = Files.isDirectory(dir.toPath(), LinkOption.NOFOLLOW_LINKS)
        val missing = names.filterNot { safe && Files.isRegularFile(File(dir,it).toPath(), LinkOption.NOFOLLOW_LINKS) }
        require(missing.isEmpty()) {
            "Missing Fidelity Tiny QA files: ${missing.joinToString()}. Supply the pinned QA bundle separately. Nothing was downloaded."
        }
    }
    fun run(dir: File, audio: FloatArray, check: ()->Unit): JSONObject {
        preflight(dir,check)
        StudioFidelityTinyDecoder.clearOldStages(dir)
        // Four lanes is the pinned ARM default reference, not automatic device-specific calibration.
        val r = StudioFidelityTinyDecoder.use(File(dir,names[0]),File(dir,names[1]),check) { m ->
            StudioFidelityTinyAligner.use(File(dir,names[2]),File(dir,names[3]),check) { a ->
                StudioFidelitySelectedGroups.run(audio,File(dir,names[4]),File(dir,names[5]),m,a,4,check)
            }
        }
        check()
        require(!r.timeline.exportEnabled && !r.prepared.subtitleExportAllowed)
        val durationMs = (audio.size.toLong() * 1000 + 15999) / 16000
        val cues = JSONArray()
        for(c in r.timeline.cues) {
            check(); require(c.startMs >= 0 && c.endMs > c.startMs && c.endMs <= durationMs) {
                "A diagnostic cue is outside the original audio. Previous result retained."
            }
            cues.put(JSONObject().put("startMs",c.startMs).put("endMs",c.endMs).put("text",c.text))
        }
        val raw = JSONArray()
        for(group in r.timeline.raw) {
            check()
            val segments = JSONArray()
            for((s,lp) in group.raw.segments) {
                segments.put(JSONObject().put("groupStart",s.start).put("groupEnd",s.end).put("text",s.text)
                    .put("id",s.id).put("seek",s.seek)
                    .put("tokens",JSONArray(s.tokens)).put("avgLogprob",lp)
                    .put("words",JSONArray().also { words ->
                        for(w in s.words) words.put(JSONObject().put("start",w.start).put("end",w.end)
                            .put("text",w.text).put("probability",w.prob))
                    }))
            }
            raw.put(JSONObject().put("scene",group.scene).put("sceneAsrOffset",r.prepared.scenes[group.scene].slice.asrOffsetSeconds)
                .put("groupOffset",group.start).put("groupEnd",group.end).put("segments",segments))
        }
        val spans=JSONArray()
        for(scene in r.prepared.scenes) {
            val sl=scene.slice
            spans.put(JSONObject().put("start",sl.asrOffsetSeconds).put("end",sl.asrEndSeconds)
                .put("firstSample",sl.startSample).put("lastSample",sl.endSample))
        }
        return JSONObject().put("sceneSpans",spans).put("logprobRejected",r.timeline.logprobRejected)
            .put("nonverbalRejected",r.timeline.nonverbalRejected).put("format",1).put("engine","fidelity-tiny-aggressive").put("export",false)
            .put("sourceSamples",audio.size).put("scenes",r.prepared.scenes.size).put("rawGroups",raw).put("cues",cues)
    }
}
