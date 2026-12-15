package com.studiosubtitle

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

enum class StudioMode(val title: String, val video: Boolean) {
    VIDEO("Video → Subtitles", true), AUDIO("Audio → Subtitles", false), EXTRACT("Extract Audio", true);
}

data class StudioProject(
    val id: String, val uri: String, val title: String, val track: Int,
    val mode: StudioMode, val fingerprint: String, val opened: Long
)
data class StudioPick(val uri: Uri, val title: String, val mode: StudioMode, val tracks: List<AudioTrack>)
data class StudioState(
    val projects: List<StudioProject> = emptyList(), val pick: StudioPick? = null,
    val active: StudioProject? = null, val cues: List<Cue> = emptyList(), val savedCues: Boolean = false,
    val preset: StudioPreset = StudioPreset.TurboQ8, val sensitivity: NativeSensitivity = NativeSensitivity.Balanced,
    val hasAudio: Boolean = false, val modelsReady: Boolean = false, val running: Boolean = false,
    val downloading: Boolean = false, val stage: String = "", val progress: Float? = null, val error: String? = null,
    val info: String? = null, val storageAudioCount: Int = 0
)

private fun sha256(input: String): String = MessageDigest.getInstance("SHA-256")
    .digest(input.toByteArray()).joinToString("") { "%02x".format(it) }

class StudioStore(private val ctx: Context) {
    private val root = File(ctx.filesDir, "studio").apply { mkdirs() }
    private val projects = File(root, "projects").apply { mkdirs() }
    private val audio = File(root, "audio").apply { mkdirs() }
    val legacyModels = File(root, "models")
    val models = File(ctx.getExternalFilesDir(null) ?: root, "studio-models").apply { mkdirs() }
    fun modelLocations(required: List<StudioModels.Model> = StudioModels.defaults): File =
        if (StudioModels.available(legacyModels, required)) legacyModels else models

    private fun entry(id: String) = File(projects, id + ".json")
    private fun cueFile(id: String) = File(projects, id + ".cues")
    fun audioFile(p: StudioProject) = File(audio, sha256(p.fingerprint + ":" + p.track) + ".wav")
    fun cachedCount() = audio.listFiles()?.count { it.extension == "wav" } ?: 0
    fun clearAudio() { audio.listFiles()?.forEach { check(it.delete() || !it.exists()) { "Could not remove cached audio." } } }

    private fun atomicWrite(file: File, content: String) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try { out.write(content.toByteArray(Charsets.UTF_8)); atomic.finishWrite(out) }
        catch (t: Throwable) { atomic.failWrite(out); throw t }
    }
    fun save(p: StudioProject) = atomicWrite(entry(p.id), JSONObject()
        .put("id", p.id).put("uri", p.uri).put("title", p.title).put("track", p.track)
        .put("mode", p.mode.name).put("fingerprint", p.fingerprint).put("opened", p.opened).toString())
    fun projects(): List<StudioProject> = projects.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull {
        runCatching {
            val j = JSONObject(AtomicFile(it).readFully().toString(Charsets.UTF_8))
            StudioProject(j.getString("id"), j.getString("uri"), j.getString("title"), j.getInt("track"),
                StudioMode.valueOf(j.getString("mode")), j.getString("fingerprint"), j.getLong("opened"))
        }.getOrNull()
    }.sortedByDescending { it.opened }
    fun hasCues(id: String) = cueFile(id).isFile
    fun loadCues(id: String): List<Cue> {
        if (!hasCues(id)) return emptyList()
        val a = JSONArray(AtomicFile(cueFile(id)).readFully().toString(Charsets.UTF_8))
        return List(a.length()) { i ->
            val j = a.getJSONObject(i)
            Cue(j.getLong("start"), j.getLong("end"), j.getString("text"))
        }
    }
    fun saveCues(id: String, cues: List<Cue>) {
        val a = JSONArray()
        cues.forEach { a.put(JSONObject().put("start", it.startMs).put("end", it.endMs).put("text", it.text)) }
        atomicWrite(cueFile(id), a.toString())
    }

    fun sourceTitle(uri: Uri): String = info(uri, OpenableColumns.DISPLAY_NAME) ?: "Untitled media"
    private fun info(uri: Uri, column: String): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(column), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }
    }.getOrNull()
    private fun readBounded(input: java.io.InputStream, bytes: ByteArray): Int {
        var position = 0
        while (position < bytes.size) {
            val n = input.read(bytes, position, bytes.size - position)
            if (n <= 0) break
            position += n
        }
        return position
    }
    fun fingerprint(uri: Uri): String {
        val size = info(uri, OpenableColumns.SIZE)
        val modified = info(uri, DocumentsContract.Document.COLUMN_LAST_MODIFIED)?.takeUnless { it == "0" }
        // This guard is conservative for providers that do not expose modification metadata:
        // include head and tail samples where seeking is supported.
        val digest = MessageDigest.getInstance("SHA-256")
        ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { fd ->
            val len = if (fd.length >= 0) fd.length else size?.toLongOrNull() ?: -1
            fd.createInputStream().use { input ->
                val bytes = ByteArray(64 * 1024)
                val n = readBounded(input, bytes)
                digest.update(bytes, 0, n)
                if (len > 2L * bytes.size) {
                    runCatching {
                        val channel = input.channel
                        channel.position(fd.startOffset + len - bytes.size)
                        val end = readBounded(input, bytes)
                        digest.update(bytes, 0, end)
                    }
                }
            }
        } ?: error("Could not open the source file.")
        return uri.toString() + "|" + size + "|" + modified + "|" +
            digest.digest().joinToString("") { "%02x".format(it) }
    }
}

object StudioModels {
    data class Model(val name: String, val url: String, val bytes: Long, val sha: String)
    val speech = Model("whisper-turbo-q8.bin",
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q8_0.bin",
        874188075, "317eb69c11673c9de1e1f0d459b253999804ec71ac4c23c17ecf5fbe24e259a1")
    val vad = Model("firered-vad.gguf",
        "https://huggingface.co/cstr/firered-vad-GGUF/resolve/f965baa5daf11f6dbad5fd10068455666980c717/firered-vad.gguf",
        2357952, "72d37db1a5d2a9db386d1452b3f54d13f97bea79710105fc65acd050ea7db600")
    val defaults = listOf(speech, vad)
    fun isReady(dir: File, model: Model): Boolean {
        val f = File(dir, model.name)
        return f.isFile && f.length() == model.bytes
    }
    fun available(dir: File, required: List<Model> = defaults) = required.all { isReady(dir, it) }

}

class StudioViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx: Context = app
    private val store = StudioStore(ctx)
    private val transfers = StudioModelTransfer(ctx, store.models)
    private var watcher: Job? = null
    private var pendingEditorExport: StudioEditorExport? = null
    private val engineSettings = ctx.getSharedPreferences("studio_engine", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(StudioState(
        preset = StudioPreset.entries.find { it.name == engineSettings.getString("preset", null) } ?: StudioPreset.TurboQ8,
        sensitivity = NativeSensitivity.entries.find { it.name == engineSettings.getString("sensitivity", null) } ?: NativeSensitivity.Balanced,
    ))
    val state = _state.asStateFlow()
    private var work: Job? = null
    private val revisions = java.util.concurrent.ConcurrentHashMap<String, Long>()

    init {
        viewModelScope.launch(Dispatchers.IO) { refresh() }
        if (transfers.hasPending(StudioPreset.allFiles)) watchModels(restore = true)
    }

    private fun refresh() {
        val projects = store.projects()
        val count = store.cachedCount()
        _state.update { s ->
            val files = s.preset.required
            s.copy(projects = projects, modelsReady = StudioModels.available(store.modelLocations(files), files),
                storageAudioCount = count)
        }
    }
    private fun runWork(initial: String, action: suspend (check: () -> Unit) -> Unit) {
        if (work?.isActive == true || watcher?.isActive == true) return
        _state.update { it.copy(running = true, stage = initial, progress = null, error = null, info = null) }
        work = viewModelScope.launch(Dispatchers.IO) {
            val scope = coroutineContext
            try { action { scope.ensureActive() } }
            catch (_: CancellationException) { _state.update { it.copy(info = "Cancelled. Completed audio is kept.") } }
            catch (e: Exception) { _state.update { it.copy(error = e.message ?: "This operation failed.") } }
            catch (e: LinkageError) { _state.update { it.copy(error = "The native engine could not load on this device. Use the ARM64 APK.") } }
            finally { _state.update { it.copy(running = false, stage = "", progress = null) }; refresh() }
        }
    }
    fun select(uri: Uri, mode: StudioMode) {
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        runWork("Reading audio tracks") {
            val tracks = StudioMedia.audioTracks(ctx, uri)
            check(tracks.isNotEmpty()) { "No supported audio track found." }
            val pick = StudioPick(uri, store.sourceTitle(uri), mode, tracks)
            _state.update { it.copy(pick = pick) }
        }
    }
    fun dismissPick() { _state.update { it.copy(pick = null) } }
    fun pickTrack(index: Int) {
        val p = _state.value.pick ?: return
        runWork("Opening project") {
            val key = store.fingerprint(p.uri)
            val id = sha256(key + ":" + index + ":" + p.mode.name)
            val record = StudioProject(id, p.uri.toString(), p.title, index, p.mode, key, System.currentTimeMillis())
            store.save(record)
            showProject(record)
        }
    }
    private fun showProject(p: StudioProject) {
        val cues = store.loadCues(p.id)
        _state.update { it.copy(active = p, pick = null, cues = cues, savedCues = store.hasCues(p.id),
            hasAudio = validAudio(p), error = null, info = null) }
    }
    private fun validAudio(p: StudioProject) = runCatching { StudioMedia.wavSampleCount(store.audioFile(p)) > 0 }.getOrDefault(false)
    fun open(p: StudioProject) = runWork("Opening project") { showProject(p) }
    fun home() { if (!_state.value.running) _state.update { it.copy(active = null, cues = emptyList(), info = null, error = null, savedCues = false) } }
    fun setPreset(preset: StudioPreset) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putString("preset", preset.name).apply()
        _state.update { it.copy(preset = preset, modelsReady = false, error = null, info = null) }
        viewModelScope.launch(Dispatchers.IO) { refresh() }
    }

    fun setSensitivity(sensitivity: NativeSensitivity) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putString("sensitivity", sensitivity.name).apply()
        _state.update { it.copy(sensitivity = sensitivity) }
    }

    fun modelSetup() = watchModels(restore = false)

    private fun watchModels(restore: Boolean) {
        if (watcher?.isActive == true) return
        val files = _state.value.preset.required
        if (!restore && StudioModels.available(store.modelLocations(files), files)) return
        _state.update { it.copy(downloading = true, stage = "Checking model downloads", error = null, info = null) }
        watcher = viewModelScope.launch(Dispatchers.IO) {
            try {
                transfers.fetch(if (restore) StudioPreset.allFiles else files, continueOnly = restore, report = ::progress)
                if (StudioModels.available(store.modelLocations(files), files)) {
                    _state.update { it.copy(info = "Models verified. Ready for offline transcription.") }
                }
            } catch (c: CancellationException) { throw c }
            catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: "Model download failed.") }
            } finally {
                _state.update { it.copy(downloading = false, stage = "", progress = null) }
                refresh()
            }
        }
    }
    private fun progress(label: String, value: Float?) { _state.update { it.copy(stage = label, progress = value?.coerceIn(0f, 1f)) } }
    fun start() {
        val selection = _state.value
        val p = selection.active ?: return
        val preset = selection.preset
        val files = preset.required
        val readyDir = store.modelLocations(files)
        runWork("Preparing audio") { check ->
            val out = store.audioFile(p)
            val reusable = validAudio(p)
            if (!reusable) {
                val uri = Uri.parse(p.uri)
                check(store.fingerprint(uri) == p.fingerprint) { "The original file changed. Import it again to make a new project." }
                StudioMedia.prepare(ctx, uri, p.track, out, { progress("Extracting audio", it) }, check)
            }
            check(validAudio(p)) { "Audio extraction did not produce a complete file." }
            _state.update { it.copy(hasAudio = true) }
            if (p.mode == StudioMode.EXTRACT) {
                _state.update { it.copy(info = "Audio is ready. Use Save audio to keep a copy.") }
                return@runWork
            }
            check(StudioModels.available(readyDir, files)) { "Download the speech models first." }
            progress(if (reusable) "Transcribing cached audio" else "Transcribing Japanese speech", null)
            val cues = NativeAsr.transcribe(out, File(readyDir, preset.model.name),
                { progress("Transcribing Japanese speech", it) }, check,
                recipe = preset.recipe, sensitivity = selection.sensitivity)
            check()
            store.saveCues(p.id, cues)
            _state.update { it.copy(cues = cues, savedCues = true,
                info = if (cues.isEmpty()) "No subtitles were found." else cues.size.toString() + " subtitles ready.") }
        }
    }
    fun cancel() { work?.cancel() }
    fun updateCues(cues: List<Cue>) {
        val id = _state.value.active?.id ?: return
        val rev = (revisions[id] ?: 0L) + 1L
        revisions[id] = rev
        _state.update { it.copy(cues = cues) }
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                synchronized(store) {
                    if (revisions[id] == rev) runCatching { store.saveCues(id, cues) }.onFailure {
                        _state.update { s -> s.copy(error = "Could not autosave edits.") }
                    }
                }
            }
        }
    }
    fun export(uri: Uri, audio: Boolean) {
        val s = _state.value
        val p = s.active ?: return
        runWork(if (audio) "Saving audio" else "Exporting subtitles") { check ->
            if (audio) check(validAudio(p)) { "The recovery copy is missing. Extract the audio again." }
            ctx.contentResolver.openOutputStream(uri, "wt")?.buffered()?.use { out ->
                if (audio) store.audioFile(p).inputStream().buffered().use { input ->
                    val b = ByteArray(128 * 1024)
                    while (true) { check(); val n = input.read(b); if (n < 0) break; out.write(b, 0, n) }
                } else out.write(Subtitle.srt(s.cues).toByteArray(Charsets.UTF_8))
            } ?: error("Could not open the export destination.")
            _state.update { it.copy(info = if (audio) "Audio saved." else "SRT exported.") }
        }
    }
    fun prepareEditorExport(output: StudioEditorExport) { pendingEditorExport = output }
    fun saveEditorExport(uri: Uri?) {
        val output = pendingEditorExport
        pendingEditorExport = null
        if (uri == null) return
        if (output == null) {
            _state.update { it.copy(error = "The export was interrupted. Open Export and try again.") }
            return
        }
        runWork("Exporting subtitles") {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use {
                it.write(output.body.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open the export destination.")
            _state.update { it.copy(info = output.extension.uppercase(java.util.Locale.ROOT) + " exported.") }
        }
    }
    fun audioPath(p: StudioProject): File = store.audioFile(p)
    fun clearAudio() = runWork("Clearing cached audio") {
        store.clearAudio()
        _state.update { it.copy(hasAudio = false, info = "Cached audio cleared. Subtitle edits and exported files were kept.") }
    }
}
