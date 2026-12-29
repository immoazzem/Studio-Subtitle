package com.studiosubtitle

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.os.Build
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import android.app.Application
import android.util.AtomicFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.coroutineContext

enum class StudioMode(val title: String, val video: Boolean) {
    VIDEO("Video → Subtitles", true), AUDIO("Audio → Subtitles", false), EXTRACT("Extract Audio", true),
    SUBTITLE_ONLY("SRT → Translation", false);
    val subtitleOnly: Boolean get() = this == SUBTITLE_ONLY
}

data class StudioProject(
    val id: String, val uri: String, val title: String, val track: Int,
    val mode: StudioMode, val fingerprint: String, val opened: Long
)
data class StudioPick(val uri: Uri, val title: String, val mode: StudioMode, val tracks: List<AudioTrack>)
data class StudioSavedPreset(
    val label: String, val first: StudioPreset, val firstSensitivity: NativeSensitivity,
    val second: StudioPreset?, val secondSensitivity: NativeSensitivity, val merge: EnsembleMerge.Strategy,
    val chronosDropNonverbal: Boolean = true,
    val chronosAlign: Boolean = false,
    val semanticScenes: Boolean = false,
    val auditokScenes: Boolean = false,
    val chronosWhisperTiming: Boolean = false,
)

data class StudioJobEvent(val elapsedMs: Long, val label: String)

private fun StudioState.recordJob(now: Long, label: String): List<StudioJobEvent> =
    if (jobTrace.lastOrNull()?.label == label) jobTrace
    else (jobTrace + StudioJobEvent((now - jobStartedMs).coerceAtLeast(0), label)).takeLast(32)

data class StudioLiveTranscript(val title: String, val total: Int = 0, val recent: List<Cue> = emptyList()) {
    fun append(cues: List<Cue>): StudioLiveTranscript {
        val usable = cues.filter { it.endMs > it.startMs && it.text.isNotBlank() }
        return if (usable.isEmpty()) this else copy(total = total + usable.size, recent = (recent + usable).takeLast(8))
    }
}

/** An empty cleaned result may only publish a raw-only first result, never replace prior work. */
internal fun studioEmptyMediaProblem(hasRaw: Boolean, hasSavedResult: Boolean): String? {
    if (hasRaw && !hasSavedResult) return null
    val reason = if (hasRaw) "No Japanese lines remained after cleanup." else "No Japanese lines were recognized."
    val kept = if (hasSavedResult) " Your saved subtitles were kept." else ""
    return reason + kept + " Check the audio track or try a different sensitivity."
}

enum class StudioMediaEditPhase { WRITING, DURABLE_RETRY, MEMORY_RETRY, CONFLICT, DAMAGED }
enum class StudioMediaEditAction { CHANGE, UNDO, REDO }
data class StudioMediaEdit(val id: String, val proposed: List<Cue>, val phase: StudioMediaEditPhase,
    val couldNotDiscard: Boolean = false, val action: StudioMediaEditAction = StudioMediaEditAction.CHANGE)

/** One open media project, in memory. Update together with the verified cues, not by observing a UI frame. */
data class StudioMediaEditHistory(val undo: List<List<Cue>> = emptyList(), val redo: List<List<Cue>> = emptyList()) {
    internal fun committed(action: StudioMediaEditAction, previous: List<Cue>, target: List<Cue>): StudioMediaEditHistory =
        when {
            action == StudioMediaEditAction.UNDO && undo.lastOrNull() == target ->
                copy(undo = undo.dropLast(1), redo = (redo + listOf(previous)).takeLast(30))
            action == StudioMediaEditAction.REDO && redo.lastOrNull() == target ->
                copy(undo = (undo + listOf(previous)).takeLast(30), redo = redo.dropLast(1))
            else -> StudioMediaEditHistory((undo + listOf(previous)).takeLast(30))
        }
}

data class StudioState(
    val projects: List<StudioProject> = emptyList(), val pick: StudioPick? = null,
    val active: StudioProject? = null, val cues: List<Cue> = emptyList(), val savedCues: Boolean = false,
    val savingSubtitleCue: Boolean = false, val mediaEdit: StudioMediaEdit? = null,
    val mediaEditHistory: StudioMediaEditHistory = StudioMediaEditHistory(),
    val preset: StudioPreset = StudioPreset.TurboQ8, val sensitivity: NativeSensitivity = NativeSensitivity.Balanced,
    val secondPreset: StudioPreset? = null, val secondSensitivity: NativeSensitivity = NativeSensitivity.Aggressive,
    val mergeStrategy: EnsembleMerge.Strategy = EnsembleMerge.Strategy.PASS1_PRIMARY,
    val savedPresets: List<StudioSavedPreset> = emptyList(),
    val hasAudio: Boolean = false, val modelsReady: Boolean = false, val running: Boolean = false,
    val speechModelsVerified: Boolean = false, val damagedSpeechModels: List<String> = emptyList(),
    val speechDownloadBytes: Long = 0L, val downloadStopping: Boolean = false,
    val downloading: Boolean = false, val stage: String = "", val progress: Float? = null, val error: String? = null,
    val info: String? = null, val storageAudioCount: Int = 0, val backgroundWork: Boolean = false,
    val jobStartedMs: Long = 0, val hasRawJapanese: Boolean = false,
    val preparedClassicCleanup: Pair<String, StudioEditorExport>? = null,
    val jobTrace: List<StudioJobEvent> = emptyList(),
    val liveTranscript: StudioLiveTranscript? = null,
    val englishTrack: StudioEnglishTrack? = null, val englishStale: Boolean = false,
    val englishFileRevision: String? = null, val englishIssue: StudioEnglishIssue? = null,
    val englishRecoveryRevision: String? = null, val englishLastOpened: StudioDiskEnglish? = null,
    val translationModelReady: Boolean = false,
    val translationModelCanCheck: Boolean = false, val translationModelDamaged: Boolean = false,
    val translating: Boolean = false, val modelCopyActive: Boolean = false,
    val queueActive: Boolean = false, val queuePauseRequested: Boolean = false,
    val jobControl: StudioJobControl = StudioJobControl.UNAVAILABLE,
    val chronosDropNonverbal: Boolean = true,
    val chronosAlign: Boolean = false,
    val semanticScenes: Boolean = false,
    val auditokScenes: Boolean = false,
    val chronosWhisperTiming: Boolean = false,
    val savedExtractedWav: String? = null, val audioSaveWarning: String? = null,
    val fasterQaStatus: String? = null, val fasterQaRawText: String? = null,
    val fastQaStatus: String? = null, val fastQaRawText: String? = null,
    val fidelityTinyQa: StudioFidelitySummary? = null,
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
        if (required.singleOrNull() == StudioTranslationModel.file) StudioInstalledTranslation.dir(models, legacyModels)
        else if (required.size == 1) StudioSpeechFiles.locations(models,legacyModels,required.single()).first()
        else if (required.all { StudioSpeechFiles.checkable(StudioSpeechFiles.state(legacyModels,it)) } &&
            required.any { !StudioSpeechFiles.checkable(StudioSpeechFiles.state(models,it)) }) legacyModels else models

    private fun entry(id: String) = File(projects, id + ".json")
    private val mediaResults = StudioMediaResultFiles(projects)
    private fun cueFile(id: String) = mediaResults.current(id).edited
    private fun englishFile(id: String) = File(projects, id + ".en.cues")
    fun audioFile(p: StudioProject) = File(audio, sha256(p.fingerprint + ":" + p.track) + ".wav")
    fun cachedCount() = audio.listFiles()?.count { it.extension == "wav" } ?: 0
    fun clearAudio() { audio.listFiles()?.forEach { check(it.delete() || !it.exists()) { "Could not remove cached audio." } } }

    private fun atomicWrite(file: File, content: String, verify: Boolean = false) =
        atomicWrite(file, content.toByteArray(Charsets.UTF_8), verify)
    private fun atomicWrite(file: File, bytes: ByteArray, verify: Boolean) {
        val atomic = AtomicFile(file)
        val out = atomic.startWrite()
        try {
            out.write(bytes)
            if (verify) out.fd.sync()
            atomic.finishWrite(out)
        } catch (t: Throwable) { atomic.failWrite(out); throw t }
        // AtomicFile can log a failed rename rather than throwing: acknowledge only committed bytes.
        if (verify && !atomic.readFully().contentEquals(bytes)) {
            throw java.io.IOException("Could not verify that the cue edits were saved.")
        }
    }
    fun save(p: StudioProject, verify: Boolean = false) = atomicWrite(entry(p.id), JSONObject()
        .put("id", p.id).put("uri", p.uri).put("title", p.title).put("track", p.track)
        .put("mode", p.mode.name).put("fingerprint", p.fingerprint).put("opened", p.opened).toString(), verify)
    fun projects(): List<StudioProject> = projects.listFiles().orEmpty().filter { it.extension == "json" }.mapNotNull {
        runCatching {
            val j = JSONObject(AtomicFile(it).readFully().toString(Charsets.UTF_8))
            StudioProject(j.getString("id"), j.getString("uri"), j.getString("title"), j.getInt("track"),
                StudioMode.valueOf(j.getString("mode")), j.getString("fingerprint"), j.getLong("opened"))
        }.getOrNull()
    }.sortedByDescending { it.opened }
    fun hasCues(id: String) = mediaResults.current(id).hasEdited()
    // Older builds wrote [] and a zero-byte SRT even when there was nothing to open.
    // A nonempty raw-only result is real and must stay available for export.
    internal fun hasMediaResult(id: String, edited: List<Cue> = loadCues(id)): Boolean =
        edited.isNotEmpty() || rawJapaneseSrt(id) != null

    fun loadCues(id: String): List<Cue> {
        if (!hasCues(id)) return emptyList()
        val a = JSONArray(AtomicFile(cueFile(id)).readFully().toString(Charsets.UTF_8))
        return List(a.length()) { i ->
            val j = a.getJSONObject(i)
            storedCue(j)
        }
    }
    private fun storedCue(row: JSONObject) = Cue(row.getLong("start"), row.getLong("end"), row.getString("text"),
        if (row.isNull("sourceId")) null else row.getString("sourceId"))
    private fun cueRow(c: Cue) = JSONObject().put("start", c.startMs).put("end", c.endMs).put("text", c.text)
        .apply { c.sourceId?.let { put("sourceId", it) } }
    private fun cueJson(cues: List<Cue>) = JSONArray().apply { cues.forEach { put(cueRow(it)) } }.toString()
    fun saveCues(id: String, cues: List<Cue>, verify: Boolean = false) =
        atomicWrite(cueFile(id), cueJson(cues), verify)

    // Both editors share this app-private record. Keep the existing filename for recovery across upgrades.
    private fun draftFile(id: String) = File(projects, id + ".media-edit")
    internal fun recordMediaDraft(id: String, previous: List<Cue>, proposed: List<Cue>) {
        // The translation fingerprint filters empty lines; an editor revision must cover every row.
        val source = sha256(cueJson(previous))
        val rows = cueJson(proposed)
        val json = JSONObject().put("version", 1).put("base", source).put("rows", JSONArray(rows))
            .put("check", sha256(source + ":" + rows))
        atomicWrite(draftFile(id), json.toString(), verify = true)
    }
    internal fun readMediaDraft(id: String, committed: List<Cue>): StudioMediaEdit? {
        val file = draftFile(id)
        // Android may have left an uncommitted .new file. It is not a verified draft.
        if (!file.exists() && !File(file.path + ".bak").exists()) return null
        val json = JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
        check(json.getInt("version") == 1)
        val source = json.getString("base")
        val a = json.getJSONArray("rows")
        val next = List(a.length()) { storedCue(a.getJSONObject(it)) }
        check(source.matches(Regex("[0-9a-f]{64}")) && json.getString("check") == sha256(source + ":" + cueJson(next)))
        if (next == committed) {
            // Death after the verified edit and before journal removal: never replay a committed edit.
            runCatching { clearMediaDraft(id) }
            return null
        }
        val phase = if (source == sha256(cueJson(committed))) StudioMediaEditPhase.DURABLE_RETRY
            else StudioMediaEditPhase.CONFLICT
        return StudioMediaEdit(id, next, phase)
    }
    internal fun clearMediaDraft(id: String) {
        val file = draftFile(id)
        // A surviving backup could resurrect a discarded draft. Delete it before the base.
        for (part in listOf(File(file.path + ".bak"), file))
            if (part.exists() && !part.delete()) throw java.io.IOException("Could not discard the private edit draft.")
        File(file.path + ".new").delete() // never authoritative
    }

    internal fun englishSnapshot(id: String, japanese: List<Cue>? = null) =
        StudioEnglishSidecar.read(englishFile(id), japanese)
    fun loadEnglish(id: String): StudioEnglishTrack? = englishSnapshot(id)?.track
    internal fun recoverableEnglish(id: String, japanese: List<Cue>) = StudioEnglishSidecar.recoverable(englishFile(id), japanese)

    internal fun expectedEnglish(id: String, revision: String?, japanese: List<Cue>): StudioDiskEnglish? {
        val disk = englishSnapshot(id, japanese)
        if (disk?.revision != revision) throw StudioEnglishFileProblem(
            if (disk == null) StudioEnglishIssue.MISSING else StudioEnglishIssue.CHANGED)
        return disk
    }

    // All StudioStore instances in this process share the same read/check/write lock.
    internal fun replaceEnglish(id: String, revision: String?, japanese: List<Cue>, track: StudioEnglishTrack) =
        synchronized(StudioEnglishSidecar) {
            expectedEnglish(id, revision, japanese)
            writeEnglish(id, track, japanese)
        }

    /** Used by the archive's fresh-ID restore. Never write through an unreadable saved copy. */
    fun saveEnglish(id: String, track: StudioEnglishTrack) {
        synchronized(StudioEnglishSidecar) { englishSnapshot(id); writeEnglish(id, track, null) }
    }

    private fun writeEnglish(id: String, track: StudioEnglishTrack, japanese: List<Cue>?): StudioDiskEnglish {
        val rows = JSONArray().apply { track.cues.forEach { put(cueRow(it)) } }
        val bytes = JSONObject().put("version", 1)
            .put("japaneseRevision", track.sourceFingerprint).put("model", track.model)
            .put("contextLines", track.contextLines).put("cues", rows).toString().toByteArray(Charsets.UTF_8)
        val next = try { StudioEnglishSidecar.decode(bytes, japanese).also { require(it.track == track) } }
            catch (_: Exception) { throw java.io.IOException("The new English track could not be verified. It was not saved.") }
        try { atomicWrite(englishFile(id), bytes, verify = true) }
        catch (_: Exception) { throw StudioEnglishFileProblem(StudioEnglishIssue.SAVE_UNVERIFIED) }
        return next
    }

    // Separate debug diagnostic namespace. Never a project cue or raw subtitle.
    internal fun loadFasterQa(id: String) = StudioFasterQaHistory.load(File(root, "faster-qa"), id)
    internal fun saveFasterQa(report: StudioFasterQaHistory.Report, gate: StudioFasterQaHistory.CommitGate, check: () -> Unit) =
        StudioFasterQaHistory.publish(File(root, "faster-qa"), report, gate, check)

    internal fun fidelityQaRoot() = File(root, "fidelity-tiny-qa")
    internal fun fastQaRoot() = File(root, "fast-qa")
    internal fun loadFastQa(id: String) = StudioFastQaHistory.load(fastQaRoot(), id)

    private fun rawSrtFile(id: String) = mediaResults.current(id).raw
    fun rawJapaneseSrt(id: String): File? = rawSrtFile(id).takeIf { it.isFile && it.length() > 0 }
    private fun rawText(cues: List<Cue>) =
        if (cues.isEmpty()) "" else Subtitle.srt(cues, preserveRecognizerSpacing = true)
    fun saveRawJapanese(id: String, cues: List<Cue>) = atomicWrite(rawSrtFile(id), rawText(cues))

    internal fun saveMediaResult(id: String, edited: List<Cue>, raw: List<Cue>, check: () -> Unit) {
        mediaResults.publish(id, { next ->
            atomicWrite(next.edited, cueJson(edited), verify = true)
            check()
            atomicWrite(next.raw, rawText(raw), verify = true)
        }, check)
    }

    fun sourceTitle(uri: Uri, fallback: String = "Untitled media"): String =
        info(uri, OpenableColumns.DISPLAY_NAME) ?: fallback

    /** Publish metadata last. Reimport of an identical source never overwrites local edits. */
    fun storeSubtitleImport(p: StudioProject, cues: List<Cue>, original: ByteArray) = synchronized(this) {
        require(p.mode.subtitleOnly && p.uri.isEmpty() && cues.isNotEmpty())
        val existing = entry(p.id).isFile && hasCues(p.id)
        if (rawJapaneseSrt(p.id) == null) atomicWrite(rawSrtFile(p.id), original, verify = true)
        if (!existing) saveCues(p.id, cues, verify = true)
        else {
            // Older imports retained row order and timestamps but not labels. Bind only against
            // the same original (URI + byte digest) and an exact boundary-by-boundary match.
            val saved = loadCues(p.id)
            if (saved.size == cues.size && saved.all { it.sourceId == null } &&
                saved.indices.all { saved[it].startMs == cues[it].startMs && saved[it].endMs == cues[it].endMs }) {
                saveCues(p.id, saved.mapIndexed { i, cue -> cue.copy(sourceId = cues[i].sourceId) }, verify = true)
            }
        }
        save(p, verify = true)
    }
    internal fun portableSnapshot(p: StudioProject, visibleCues: List<Cue>,
        verifyEnglish: (StudioDiskEnglish?) -> Unit = {}): PortableSubtitleProject = synchronized(this) {
        check(entry(p.id).isFile && hasCues(p.id)) { "There are no saved subtitle cues to back up." }
        val saved = loadCues(p.id)
        check(saved.isNotEmpty() && saved == visibleCues) { "Cue edits are still saving. Try again after they finish." }
        val raw = rawSrtFile(p.id)
        check(!raw.exists() || raw.isFile && raw.length() > 0L) { "The stored original is damaged. No backup was made." }
        val original = rawJapaneseSrt(p.id)?.inputStream()?.use { StudioSrtImport.readSource(it) }
        val english = englishSnapshot(p.id, saved)
        verifyEnglish(english)
        PortableSubtitleProject(p.title, saved, original, english?.track)
    }

    /** Never accept an ID or storage location from the backup. Metadata is the visibility marker;
     * interrupted staging files therefore cannot appear as a restored project. */
    internal fun restorePortable(v: PortableSubtitleProject, checkCancelled: () -> Unit = {}): StudioProject = synchronized(this) {
        val id = sha256("portable:" + java.util.UUID.randomUUID())
        val files = listOf(entry(id), cueFile(id), englishFile(id), rawSrtFile(id))
        check(files.none { f -> listOf(f,File(f.path + ".bak"),File(f.path + ".new")).any { it.exists() } })
        val p = StudioProject(id, "", v.title, -1, StudioMode.SUBTITLE_ONLY, id, System.currentTimeMillis())
        try {
            checkCancelled()
            v.original?.let { atomicWrite(rawSrtFile(id), it, verify = true) }
            checkCancelled(); saveCues(id, v.japanese, verify = true)
            v.english?.let { checkCancelled(); saveEnglish(id, it) }
            checkCancelled(); save(p, verify = true)
            p
        } catch(t: Throwable) {
            files.forEach { AtomicFile(it).delete() }
            throw t
        }
    }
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
    val whisperSeg = Model("whisperseg-ja-asmr.onnx",
        "https://huggingface.co/TransWithAI/Whisper-Vad-EncDec-ASMR-onnx/resolve/6ac29e2cbf2f4f8e9b639861766a8639dd666e9c/model.onnx",
        119137398, "cd47513515766d57f740e3094440dbbca9ab87e026b9cf21540d7ad588c0e047")
    val japaneseAligner = Model("wav2vec2-large-xlsr-53-japanese-q4_k.gguf",
        "https://huggingface.co/cstr/wav2vec2-large-xlsr-53-japanese-GGUF/resolve/16c3b21fe7858426806f4bf795578497e0b5dad2/wav2vec2-large-xlsr-53-japanese-q4_k.gguf",
        231505920, "080cf27f2ab700a296ceb9bccd61275ec29424a7eb9a80009f3dd0b10d52f29b")
    // Exact WhisperJAV v1.10.4 CrispASR timing model, not an ASR preset.
    val whisperTimer = Model("ggml-small.bin",
        "https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-small.bin",
        487601967, "1be3a9b2063867b937e64e2ec7483364a79917e157fa98c5d94b5c1fffea987b")
    val defaults = listOf(speech, vad)
    fun isReady(dir: File, model: Model): Boolean {
        if (model == StudioTranslationModel.file) return StudioInstalledTranslation.stateIn(dir) == StudioInstalledTranslation.State.VERIFIED
        return StudioSpeechFiles.state(dir,model) == StudioSpeechFiles.State.VERIFIED
    }
    fun available(dir: File, required: List<Model> = defaults) = required.all { isReady(dir, it) }

}

class StudioViewModel internal constructor(app: Application, private val savedTranslator: SavedTrackTranslator) : AndroidViewModel(app) {
    constructor(app: Application) : this(app, StudioTextTranslator)
    private val ctx: Context = app
    private val store = StudioStore(ctx)
    private val transfers = StudioModelTransfer(ctx, store.models)
    private val backups = StudioModelBackup(ctx, store)
    internal val ownedPipeline: StudioOwnedPipeline? = StudioOwnedFixtureFactory.create(ctx)
    internal fun ownedBufferedForQa(): Long = ownedPipeline?.bufferedForQa() ?: 0L
    private val automaticAudio by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) StudioAutomaticAudio(ctx) else null
    }
    private val _modelAssets = MutableStateFlow<List<StudioBackupAsset>>(emptyList())
    internal val modelAssets = _modelAssets.asStateFlow()
    private val diagnostics = StudioDebugLog(ctx)
    fun debugLogToCopy(): String = diagnostics.copyText(_state.value)
    private val queue = StudioQueueStore(ctx)
    internal val batchEntries = queue.entries
    private var watcher: Job? = null
    private val downloadRequestLock = Any()
    /** One deadline epoch. Only Studio's observer waits; Android continues the original HTTP rows. */
    private class TrackerDeadline : CancellationException("Android ended background model tracking") {
        val wake = CompletableDeferred<Unit>()
    }
    private class DownloadControl(explicitlyStarted: Boolean, @Volatile var ticket: StudioParkedDownload? = null) {
        val stop = AtomicBoolean(ticket?.stop == true)
        val automaticNotice = AtomicBoolean(explicitlyStarted)
        val deadline = AtomicReference<TrackerDeadline?>(null)
    }
    private var activeDownloadControl: DownloadControl? = null
    @Volatile private var unusablePark = false
    private val parkedTracker = MutableStateFlow<TrackerDeadline?>(null)
    private var pendingEditorExport: StudioEditorExport? = null
    private val engineSettings = ctx.getSharedPreferences("studio_engine", Context.MODE_PRIVATE)
    private fun savedPresets(): List<StudioSavedPreset> = runCatching {
        val list = JSONArray(engineSettings.getString("namedPresets", "[]") ?: "[]")
        List(list.length()) { i ->
            val row = list.getJSONObject(i)
            StudioSavedPreset(row.getString("label"), StudioPreset.valueOf(row.getString("first")),
                NativeSensitivity.valueOf(row.getString("firstSensitivity")),
                row.optString("second").takeIf(String::isNotEmpty)?.let { StudioPreset.valueOf(it) },
                NativeSensitivity.valueOf(row.getString("secondSensitivity")),
                EnsembleMerge.Strategy.fromId(row.getString("merge")), row.optBoolean("chronosDropNonverbal", true), row.optBoolean("chronosAlign", false), row.optBoolean("semanticScenes", false),
                row.optBoolean("auditokScenes", false), row.optBoolean("chronosWhisperTiming", false))
        }
    }.getOrDefault(emptyList())

    private val _state = MutableStateFlow(StudioState(
        preset = StudioPreset.entries.find { it.name == engineSettings.getString("preset", null) } ?: StudioPreset.TurboQ8,
        sensitivity = NativeSensitivity.entries.find { it.name == engineSettings.getString("sensitivity", null) } ?: NativeSensitivity.Balanced,
        secondPreset = StudioPreset.entries.find { it.name == engineSettings.getString("secondPreset", null) },
        secondSensitivity = NativeSensitivity.entries.find { it.name == engineSettings.getString("secondSensitivity", null) }
            ?: NativeSensitivity.Aggressive,
        mergeStrategy = EnsembleMerge.Strategy.entries.find { it.id == engineSettings.getString("mergeStrategy", null) }
            ?: EnsembleMerge.Strategy.PASS1_PRIMARY,
        savedPresets = savedPresets(),
        chronosDropNonverbal = engineSettings.getBoolean("chronosDropNonverbal", true),
        chronosAlign = engineSettings.getBoolean("chronosAlign", false),
        semanticScenes = engineSettings.getBoolean("semanticScenes", false),
        auditokScenes = engineSettings.getBoolean("auditokScenes", false),
        chronosWhisperTiming = engineSettings.getBoolean("chronosWhisperTiming", false),
    ))
    val state = _state.asStateFlow()
    private var work: Job? = null
    private val pauseGate = StudioPauseGate { phase -> _state.update { it.copy(jobControl = phase) } }
    private val revisions = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val classicLongPreviewGate = java.util.concurrent.atomic.AtomicReference<java.util.concurrent.atomic.AtomicInteger?>()
    private val fasterQaGate = java.util.concurrent.atomic.AtomicReference<StudioFasterQaHistory.CommitGate?>()
    private val fidelityQaGate = java.util.concurrent.atomic.AtomicReference<StudioFasterQaHistory.CommitGate?>()
    private val fastQaGate = java.util.concurrent.atomic.AtomicReference<StudioFasterQaHistory.CommitGate?>()

    init {
        viewModelScope.launch(Dispatchers.IO) { backups.cleanInterruptedRestore(); refresh() }
        val catalog = downloadCatalog()
        try {
            val saved = transfers.readParked(catalog)
            if (saved != null || transfers.hasPending(catalog)) watchModels(restore = true, parked = saved)
        } catch (e: Exception) {
            // A corrupt/newer scoped receipt is NOT evidence of consent to stop the whole catalog.
            unusablePark = true
            _state.update { it.copy(error=e.message ?: "The previous model selection could not be read. Existing downloads were left alone.") }
        }
    }

    private fun refresh() {
        val projects = store.projects()
        val count = store.cachedCount()
        _modelAssets.value = backups.installed()
        val translationDir = translationModelDir()
        _state.update { s ->
            val selected = selectedSpeechFiles(s).associateWith(::speechState)
            val needed = selected.filterValues { !StudioSpeechFiles.checkable(it) }
            s.copy(projects = projects, modelsReady = needed.isEmpty(),
                speechModelsVerified = selected.values.all { it == StudioSpeechFiles.State.VERIFIED },
                damagedSpeechModels = needed.filterValues { it == StudioSpeechFiles.State.DAMAGED }.keys.map { it.name },
                speechDownloadBytes = needed.keys.sumOf { it.bytes }, storageAudioCount = count,
                translationModelReady = savedTranslator.isReady(translationDir),
                translationModelCanCheck = savedTranslator.canCheckLocal(translationDir),
                translationModelDamaged = savedTranslator.needsReplacement(translationDir))
        }
    }
    private fun runLocalWork(operation: StudioLocalOperation, action: suspend (check: () -> Unit) -> Unit) =
        runWork(operation.label, background = false, localOperation = operation, action = action)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun runWork(initial: String, background: Boolean, translating: Boolean = false,
        modelCopy: Boolean = false, pausable: Boolean = false, localOperation: StudioLocalOperation? = null,
        action: suspend (check: () -> Unit) -> Unit) {
        if (_state.value.running || _state.value.downloading || _state.value.savingSubtitleCue || work?.isActive == true || watcher?.isActive == true) return
        val acceptedAt = SystemClock.elapsedRealtime()
        _state.update { current ->
            current.copy(running = true, backgroundWork = background, translating = translating, modelCopyActive = modelCopy,
                jobStartedMs = if (background) acceptedAt else current.jobStartedMs,
                jobTrace = if (background) listOf(StudioJobEvent(0, initial)) else current.jobTrace,
                stage = initial, progress = null, error = null, info = null, liveTranscript = null)
        }
        pauseGate.begin(pausable)
        work = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            val scope = coroutineContext
            if (background) diagnostics.begin(initial, _state.value)
            var outcome = "Finished"
            try {
                scope.ensureActive()
                action { pauseGate.checkpoint { scope.ensureActive() } }
            }
            catch (_: CancellationException) {
                outcome = "Cancelled"
                _state.update { it.copy(info = it.info ?: when {
                    translating -> "Translation cancelled. Both saved tracks were kept."
                    modelCopy -> "Model copy cancelled. Completed copies were kept."
                    else -> "Cancelled. Completed audio is kept."
                }) }
            }
            catch (e: Exception) {
                outcome = "Failed: " + e.javaClass.simpleName
                localOperation?.let { diagnostics.localFailure(it, SystemClock.elapsedRealtime() - acceptedAt, e) }
                _state.update { it.copy(error = e.message ?: "This operation failed.") }
            }
            catch (e: LinkageError) {
                localOperation?.let { diagnostics.localFailure(it, SystemClock.elapsedRealtime() - acceptedAt, e) }
                val nativeLoad = e is UnsatisfiedLinkError
                outcome = if (nativeLoad) "Native linkage failed" else "Component initialization failed"
                diagnostics.note(outcome + ": " + e.javaClass.simpleName +
                    (e.cause?.let { " (" + it.javaClass.simpleName + ")" } ?: ""))
                _state.update { it.copy(error = if (nativeLoad)
                    "The native engine could not load on this device. Use the ARM64 APK."
                    else "An app component could not initialize. Copy the debug log for details.") }
            }
            finally {
                pauseGate.finish()
                if (background) diagnostics.finish(outcome)
                _state.update { current ->
                    val finish = current.error?.let { "Stopped: " + it } ?: current.info ?: "Processing finished"
                    current.copy(running = false, backgroundWork = false, translating = false, modelCopyActive = false, stage = "", progress = null, liveTranscript = null,
                        jobTrace = if (background) current.recordJob(SystemClock.elapsedRealtime(), finish) else current.jobTrace)
                }
                refresh()
            }
        }
        if (background) StudioBackgroundService.show(ctx, StudioBackgroundKind.MEDIA)
    }
    fun select(uri: Uri, mode: StudioMode) {
        if (mode.subtitleOnly) {
            importSubtitle(uri)
            return
        }
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        runLocalWork(StudioLocalOperation.READ_AUDIO_TRACKS) {
            val tracks = StudioMedia.audioTracks(ctx, uri)
            check(tracks.isNotEmpty()) { "No supported audio track found." }
            val pick = StudioPick(uri, store.sourceTitle(uri), mode, tracks)
            _state.update { it.copy(pick = pick) }
        }
    }
    private fun importSubtitle(uri: Uri) = runLocalWork(StudioLocalOperation.READ_SUBTITLES) { check ->
        val digest = MessageDigest.getInstance("SHA-256")
        // Only read the file the person picked. The private project retains its own
        // text copy, not a persistent provider permission or a playback URI.
        val original = ctx.contentResolver.openInputStream(uri)?.use { input ->
            java.security.DigestInputStream(input, digest).use { StudioSrtImport.readSource(it, check) }
        } ?: error("Could not open the subtitle file.")
        val cues = StudioSrtImport.parseProject(original, check)
        check()
        val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }
        val id = sha256("srt:" + uri.toString() + ":" + fingerprint)
        val title = store.sourceTitle(uri, "Imported subtitles.srt").filterNot {
            it.isISOControl() || it == '/' || it == '\\'
        }.take(180).ifBlank { "Imported subtitles.srt" }
        val project = StudioProject(id, "", title, -1, StudioMode.SUBTITLE_ONLY,
            "srt:" + fingerprint, System.currentTimeMillis())
        store.storeSubtitleImport(project, cues, original)
        showProject(project)
        _state.update { it.copy(info = "Subtitle project ready.") }
    }

    fun dismissPick() { _state.update { it.copy(pick = null) } }
    fun pickTrack(index: Int) {
        val p = _state.value.pick ?: return
        runLocalWork(StudioLocalOperation.OPEN_PROJECT) {
            val key = store.fingerprint(p.uri)
            val id = sha256(key + ":" + index + ":" + p.mode.name)
            val record = StudioProject(id, p.uri.toString(), p.title, index, p.mode, key, System.currentTimeMillis())
            store.save(record)
            showProject(record)
        }
    }
    private fun showProject(p: StudioProject) {
        val cues = store.loadCues(p.id)
        var englishIssue: StudioEnglishIssue? = null
        val startedEnglish = SystemClock.elapsedRealtime()
        val english = try { store.englishSnapshot(p.id, cues) } catch (e: StudioEnglishFileProblem) {
            diagnostics.localFailure(StudioLocalOperation.READ_ENGLISH, SystemClock.elapsedRealtime() - startedEnglish, e)
            englishIssue = e.issue
            null
        }
        val recoveryRevision = englishIssue?.let { recoveryRevisionFor(p.id, cues, it) }
        val track = english?.track
        val edit = if (p.mode != StudioMode.EXTRACT) {
            val started = SystemClock.elapsedRealtime()
            try { store.readMediaDraft(p.id, cues) } catch (e: Exception) {
                val op = if (p.mode.subtitleOnly) StudioLocalOperation.READ_SRT_EDIT else StudioLocalOperation.READ_MEDIA_EDIT
                diagnostics.localFailure(op, SystemClock.elapsedRealtime() - started, e)
                StudioMediaEdit(p.id, emptyList(), StudioMediaEditPhase.DAMAGED)
            }
        } else null
        val qa: Result<StudioFasterQaHistory.Report?> = if (!p.mode.subtitleOnly &&
            (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            runCatching { store.loadFasterQa(p.id) } else Result.success(null)
        val fastQa: Result<StudioFastQaHistory.Report?> = if ((p.mode == StudioMode.AUDIO || p.mode == StudioMode.VIDEO) &&
            (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            runCatching { store.loadFastQa(p.id) } else Result.success(null)
        val fidelity = if (!p.mode.subtitleOnly && (ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
            runCatching { StudioFidelityProjectHistory.read(store.fidelityQaRoot(), p.id) }.getOrNull() else null
        _state.update { it.copy(active = p, pick = null, cues = cues, savingSubtitleCue = edit != null, mediaEdit = edit,
            mediaEditHistory = StudioMediaEditHistory(),
            savedCues = if (p.mode.subtitleOnly) store.hasCues(p.id) else store.hasMediaResult(p.id, cues), fidelityTinyQa = fidelity,
            fastQaStatus = fastQa.getOrNull()?.let(StudioClassicFastProjectQa::statusText)
                ?: if (fastQa.isFailure) "Saved Fast QA diagnostic could not be opened." else null,
            fastQaRawText = fastQa.getOrNull()?.let(StudioClassicFastProjectQa::rawDisplay),
            fasterQaStatus = qa.getOrNull()?.statusText ?: if (qa.isFailure) "Saved Faster QA diagnostic could not be opened." else null,
            fasterQaRawText = qa.getOrNull()?.rawDisplay,
            hasAudio = !p.mode.subtitleOnly && validAudio(p), hasRawJapanese = store.rawJapaneseSrt(p.id) != null,
            savedExtractedWav = savedExtractedWav(p), audioSaveWarning = null,
            englishTrack = track, englishStale = track?.matches(cues) == false,
            englishFileRevision = english?.revision, englishIssue = englishIssue,
            englishRecoveryRevision = recoveryRevision, englishLastOpened = null,
            error = englishIssue?.notice, info = null) }
    }
    private fun validAudio(p: StudioProject) = runCatching { StudioMedia.wavSampleCount(store.audioFile(p)) > 0 }.getOrDefault(false)
    fun open(p: StudioProject) = runLocalWork(StudioLocalOperation.OPEN_PROJECT) { showProject(p) }
    fun home() { if (!_state.value.running && !_state.value.savingSubtitleCue) _state.update { it.copy(active = null, cues = emptyList(), mediaEditHistory = StudioMediaEditHistory(), info = null, error = null, savedCues = false, hasRawJapanese = false,
        englishTrack = null, englishStale = false, englishFileRevision = null, englishIssue = null, englishRecoveryRevision = null, englishLastOpened = null, fidelityTinyQa = null, fasterQaStatus = null, fasterQaRawText = null, fastQaStatus = null, fastQaRawText = null) } }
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

    fun setSecondPreset(preset: StudioPreset?) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putString("secondPreset", preset?.name).apply()
        _state.update { it.copy(secondPreset = preset, modelsReady = false, error = null, info = null) }
        viewModelScope.launch(Dispatchers.IO) { refresh() }
    }

    fun setSecondSensitivity(sensitivity: NativeSensitivity) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putString("secondSensitivity", sensitivity.name).apply()
        _state.update { it.copy(secondSensitivity = sensitivity) }
    }

    fun setMergeStrategy(strategy: EnsembleMerge.Strategy) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putString("mergeStrategy", strategy.id).apply()
        _state.update { it.copy(mergeStrategy = strategy) }
    }

    fun setChronosDropNonverbal(value: Boolean) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putBoolean("chronosDropNonverbal", value).apply()
        _state.update { it.copy(chronosDropNonverbal = value) }
    }

    fun setChronosAlignment(value: Boolean) = setChronosTiming(align = value, whisper = false)

    fun selectChronosWhisperTiming() = setChronosTiming(align = false, whisper = true)

    fun selectChronosCombinedTiming() = setChronosTiming(align = true, whisper = true)

    private fun setChronosTiming(align: Boolean, whisper: Boolean) {
        if (_state.value.running || _state.value.downloading) return
        engineSettings.edit().putBoolean("chronosAlign", align).putBoolean("chronosWhisperTiming", whisper).apply()
        _state.update { it.copy(chronosAlign = align, chronosWhisperTiming = whisper,
            modelsReady = false, error = null, info = null) }
        viewModelScope.launch(Dispatchers.IO) { refresh() }
    }

    fun setSemanticScenes(value: Boolean) = setSceneMethod(semantic = value, auditok = false)

    fun selectAuditokScenes() = setSceneMethod(semantic = false, auditok = true)

    private fun setSceneMethod(semantic: Boolean, auditok: Boolean) {
        val state = _state.value
        if (state.running || state.downloading) return
        engineSettings.edit().putBoolean("semanticScenes", semantic).putBoolean("auditokScenes", auditok).apply()
        _state.update { it.copy(semanticScenes = semantic, auditokScenes = auditok, error = null, info = null) }
    }

    fun saveNamedPreset(input: String): String? {
        val name = input.trim()
        val state = _state.value
        if (state.running || state.downloading) return "Wait for the current operation."
        if (name.isBlank() || name.length > 48) return "Use a name with 1–48 characters."
        if (state.savedPresets.any { it.label.equals(name, ignoreCase = true) }) return "That name already exists."
        if (state.savedPresets.size >= 50) return "The 50-preset limit has been reached."
        val next = state.savedPresets + StudioSavedPreset(name, state.preset, state.sensitivity,
            state.secondPreset, state.secondSensitivity, state.mergeStrategy, state.chronosDropNonverbal, state.chronosAlign, state.semanticScenes, state.auditokScenes, state.chronosWhisperTiming)
        val encoded = JSONArray()
        next.forEach {
            encoded.put(JSONObject().put("label", it.label).put("first", it.first.name)
                .put("firstSensitivity", it.firstSensitivity.name).put("second", it.second?.name ?: "")
                .put("secondSensitivity", it.secondSensitivity.name).put("merge", it.merge.id).put("chronosDropNonverbal", it.chronosDropNonverbal)
                .put("chronosAlign", it.chronosAlign).put("semanticScenes", it.semanticScenes).put("auditokScenes", it.auditokScenes)
                .put("chronosWhisperTiming", it.chronosWhisperTiming))
        }
        engineSettings.edit().putString("namedPresets", encoded.toString()).apply()
        _state.update { it.copy(savedPresets = next) }
        return null
    }

    fun loadNamedPreset(saved: StudioSavedPreset) {
        val state = _state.value
        if (state.running || state.downloading) return
        val whisper = saved.chronosWhisperTiming
        engineSettings.edit().putString("preset", saved.first.name)
            .putString("sensitivity", saved.firstSensitivity.name).putString("secondPreset", saved.second?.name)
            .putString("secondSensitivity", saved.secondSensitivity.name).putString("mergeStrategy", saved.merge.id).putBoolean("chronosDropNonverbal", saved.chronosDropNonverbal)
            .putBoolean("chronosAlign", saved.chronosAlign).putBoolean("semanticScenes", saved.semanticScenes).putBoolean("auditokScenes", saved.auditokScenes)
            .putBoolean("chronosWhisperTiming", whisper).apply()
        _state.update { it.copy(preset = saved.first, sensitivity = saved.firstSensitivity,
            secondPreset = saved.second, secondSensitivity = saved.secondSensitivity,
            mergeStrategy = saved.merge, chronosDropNonverbal = saved.chronosDropNonverbal, chronosAlign = saved.chronosAlign, semanticScenes = saved.semanticScenes, auditokScenes = saved.auditokScenes, chronosWhisperTiming = whisper, modelsReady = false, error = null, info = null) }
        viewModelScope.launch(Dispatchers.IO) { refresh() }
    }

    private fun selectedSpeechFiles(s: StudioState) = listOfNotNull(s.preset,s.secondPreset).flatMap { p ->
        p.required + listOfNotNull(chronosTimingModel(p,s.chronosAlign),chronosWhisperTimingModel(p,s.chronosWhisperTiming))
    }.distinctBy { it.name }
    private fun speechState(pin: StudioModels.Model) = StudioSpeechFiles.state(store.modelLocations(listOf(pin)),pin)
    private fun missingModelFiles(s: StudioState) = selectedSpeechFiles(s).filterNot { StudioSpeechFiles.checkable(speechState(it)) }

    /** Called only when the actual repair dialog is presented. This is metadata, not a model read. */
    fun reviewModelRepairs(names: Collection<String>) = HashMap(downloadCatalog().filter { it.name in names }
        .associate { it.name to StudioSpeechFiles.repairSelection(File(store.models, it.name)) })

    fun modelSetup(replace: Map<String,String> = emptyMap()) {
        ownedPipeline?.let { selected ->
            // Never reinterpret a repair consent for an installed model as consent for a fixture.
            if (replace.isEmpty() && !_state.value.running && !_state.value.downloading) selected.start()
            return
        }
        if (watchModels(restore = false, replace = replace))
            StudioBackgroundService.show(ctx, StudioBackgroundKind.DOWNLOAD)
    }
    fun trackRunningJob(explicit: Boolean = false) {
        val current = _state.value
        if (current.downloading) {
            // A late notification-permission result is not fresh consent to restart a retired
            // service. The dedicated "Track in notifications" button remains an explicit choice.
            if (explicit || synchronized(downloadRequestLock) {
                    activeDownloadControl?.let { it.automaticNotice.get() && !it.stop.get() } == true
                }) StudioBackgroundService.show(ctx, StudioBackgroundKind.DOWNLOAD)
        } else if (current.backgroundWork) StudioBackgroundService.show(ctx, StudioBackgroundKind.MEDIA)
    }
    internal fun backgroundTimeLimit(download: Boolean) {
        if (download) {
            synchronized(downloadRequestLock) {
                val control = activeDownloadControl ?: return
                if (control.stop.get() || !control.deadline.compareAndSet(null, TrackerDeadline())) return
                control.automaticNotice.set(false)
            }
            // StudioBackgroundService stops immediately. The single worker yields at its next
            // existing control check, without cancelling Android or a concurrently confirmed Stop.
        } else {
            _state.update { it.copy(info = if (it.translating) "Android paused translation. Both saved subtitle tracks were kept."
                else "Android reached its background processing limit. Completed audio is kept.") }
            cancel()
        }
    }

    /** Launched only while an Activity is RESUMED; never enqueues a row or starts a service. */
    internal suspend fun recoverModelTrackerWhileResumed() {
        parkedTracker.collect { epoch -> epoch?.wake?.complete(Unit) }
    }

    private suspend fun awaitVisibleTracker(control: DownloadControl, epoch: TrackerDeadline, models: List<StudioModels.Model>,
                                            translation: Boolean, issues: StudioModelTransfer.Issues) {
        val notice = "Android stopped background tracking. Model transfers remain with Downloads."
        synchronized(downloadRequestLock) {
            if (control.stop.get()) throw CancellationException("Explicit stop of selected model transfers")
            // Publish the exact durable selection before the UI/foreground service can observe a park.
            control.ticket = transfers.park(models,_state.value.jobStartedMs,translation,issues.first?.message,control.ticket)
            _state.update { it.copy(downloading = false, stage = "", progress = null, info = notice,
                jobTrace = it.recordJob(SystemClock.elapsedRealtime(), notice)) }
            parkedTracker.value = epoch
        }
        // No open file, network request, timer, OS polling or occupied thread here. Keeping the
        // same logical owner lets even an already-queued positive Stop action settle its group.
        try { epoch.wake.await() } finally {
            parkedTracker.compareAndSet(epoch, null)
            control.deadline.compareAndSet(epoch, null)
        }
        coroutineContext.ensureActive()
        synchronized(downloadRequestLock) {
            if (control.stop.get()) throw CancellationException("Explicit stop of selected model transfers")
            val phase = "Reconnecting to existing Android downloads"
            _state.update { it.copy(downloading = true, stage = phase, progress = null, info = null,
                jobTrace = it.recordJob(SystemClock.elapsedRealtime(), phase)) }
        }
    }

    private fun downloadCatalog() = studioBackupCatalog()
    private fun translationModelDir() = store.modelLocations(listOf(StudioTranslationModel.file))
    fun downloadTranslationModel(reviewed: Map<String,String>) {
        val dir = translationModelDir()
        if (reviewed.isEmpty() && savedTranslator.canCheckLocal(dir)) {
            _state.update { it.copy(translationModelReady = savedTranslator.isReady(dir), translationModelCanCheck = true,
                translationModelDamaged = false, info = "A local translator is available. Tap Translate to check it and translate.") }
            return
        }
        if (watchModels(restore = false, translationOnly = true, replace = reviewed))
            StudioBackgroundService.show(ctx, StudioBackgroundKind.DOWNLOAD)
    }

    fun saveModelBackups(keys: List<String>, folder: Uri) {
        val selected = keys.distinct().take(32)
        if (selected.isEmpty()) return
        runWork("Preparing model backup", background = true, modelCopy = true) { check ->
            var saved = 0
            var lastName: String? = null
            var firstError: String? = null
            for ((index, key) in selected.withIndex()) {
                check()
                try {
                    val report = modelCopyProgress("Saving model backup ${index + 1}/${selected.size}")
                    lastName = backups.saveToFolder(key, folder, check) { bytes, total -> report(bytes, total) }
                    saved++
                } catch (c: CancellationException) { throw c }
                catch (e: Exception) {
                    diagnostics.note("Model backup failed: " + e.javaClass.simpleName)
                    if (firstError == null) firstError = when (e) {
                        is IllegalStateException -> e.message
                        else -> "Cannot write a verified copy to that folder."
                    }
                }
            }
            val skipped = selected.size - saved
            _state.update { it.copy(info = when (saved) {
                0 -> null
                1 -> "Model backup saved: $lastName"
                else -> "$saved verified model backups saved."
            }, error = if (skipped > 0) "$skipped model(s) not saved. " +
                (firstError ?: "Choose a local folder with more space.") else null) }
        }
    }

    fun restoreModelsFromBackup(files: List<Uri>) {
        val selected = files.distinct()
        if (selected.isEmpty()) return
        if (selected.size > 32) {
            _state.update { it.copy(error = "Choose up to 32 backup files at a time.") }
            return
        }
        runWork("Checking model backup files", background = true, modelCopy = true) { check ->
            var restored = 0
            var firstError: String? = null
            val names = mutableSetOf<String>()
            for ((index, uri) in selected.withIndex()) {
                check()
                try {
                    val model = backups.restore(uri, check, modelCopyProgress("Restoring model ${index + 1}/${selected.size}"))
                    restored++
                    names.add(model.name)
                } catch (c: CancellationException) { throw c }
                catch (e: Exception) {
                    // Do not leak the chosen provider URI or supplied file name in job diagnostics.
                    diagnostics.note("Model restore rejected: " + e.javaClass.simpleName)
                    if (firstError == null) firstError = when (e) {
                        is IllegalStateException -> e.message
                        else -> "Android could not read one of the chosen files."
                    }
                }
            }
            val skipped = selected.size - restored
            val success = when (names.size) {
                0 -> "No models were restored."
                1 -> "1 verified model restored."
                else -> "${names.size} verified models restored."
            }
            _state.update { it.copy(info = success,
                error = if (skipped > 0) "$skipped file(s) not restored. " + (firstError ?: "Check the selected backup.") else null) }
        }
    }

    /** Large files can stream thousands of buffers a second; only publish new percentages. */
    private fun modelCopyProgress(label: String): (Long, Long?) -> Unit {
        var last: Int? = null
        progress(label, null)
        return { bytes, total ->
            val percent = total?.takeIf { it > 0 }?.let { ((bytes * 100) / it).toInt().coerceIn(0, 100) }
            if (percent != last) {
                last = percent
                progress(label, percent?.let { it / 100f })
            }
        }
    }

    // The observer and Android's transfers have different lifetimes. Only this explicit UI command
    // asks the single writer to discard system jobs. Ordinary lifecycle cancellation never does.
    fun stopModelDownloads() {
        synchronized(downloadRequestLock) {
            val control = activeDownloadControl ?: return
            if (control.stop.get()) return
            try { control.ticket?.let(transfers::admitParkedStop) }
            catch (e: Exception) {
                _state.update { it.copy(error="Stop could not be confirmed. Existing transfers are still being checked. Try Stop again or reopen Studio.") }
                return
            }
            control.stop.set(true) // admission only AFTER a parked operation's choice is durable
            _state.update { it.copy(downloading = true, downloadStopping = true, stage = "Stopping model downloads", progress = null,
                jobTrace = it.recordJob(SystemClock.elapsedRealtime(), "Stopping model downloads")) }
            control.deadline.get()?.wake?.complete(Unit)
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun watchModels(restore: Boolean, translationOnly: Boolean = false, replace: Map<String,String> = emptyMap(),
                            parked: StudioParkedDownload? = null): Boolean {
        if (_state.value.running || work?.isCompleted == false || watcher?.isCompleted == false || _state.value.downloading) return false
        // An explicitly reviewed file may have become a fresh same-length candidate while the
        // dialog was visible. Check it once on the worker rather than silently dropping the tap.
        val files = if (restore) emptyList() else if (translationOnly) listOf(StudioTranslationModel.file) else selectedSpeechFiles(_state.value).filter {
            it.name in replace || !StudioSpeechFiles.checkable(speechState(it))
        }
        if (!restore && files.isEmpty()) return false
        if (!restore && !translationOnly && files.any { speechState(it)==StudioSpeechFiles.State.DAMAGED && it.name !in replace }) {
            _state.update { it.copy(error="Review the damaged speech models before replacing them.") }
            viewModelScope.launch(Dispatchers.IO) { refresh() }
            return false
        }
        val now = SystemClock.elapsedRealtime()
        val sameBoot = parked != null && transfers.sameBoot(parked, now)
        if (parked?.stop == true && !sameBoot) {
            unusablePark = true
            _state.update { it.copy(error="Studio could not confirm the same Android boot for the previous Stop. No transfer was discarded. Review the models before choosing a new download.") }
            return false
        }
        if (!restore && transfers.hasParked() && !unusablePark) {
            _state.update { it.copy(error="An earlier model selection still needs to be checked. Reopen Studio before starting another download.") }
            return false
        }
        // Only a new explicit choice may retire an unusable receipt. No system row is removed.
        val recheckExplicitChoice = !restore && unusablePark
        val selected = if (parked != null) {
            val catalog=downloadCatalog().associateBy { it.name }
            parked.members.map { catalog.getValue(it.name) }
        } else if (restore) downloadCatalog() else files
        val wantsTranslation = parked?.translation ?: translationOnly
        val control = DownloadControl(explicitlyStarted = !restore, ticket = parked)
        val issues = StudioModelTransfer.Issues(parked?.issue?.let { IllegalStateException(it) }) { e ->
            control.ticket?.let { transfers.rememberParkedIssue(it,e.message ?: "Model download failed.") }
        }
        val stop = control.stop
        synchronized(downloadRequestLock) { activeDownloadControl = control }
        val initial = when { control.stop.get() -> "Finishing your previous Stop"
            parked != null -> "Reconnecting to existing Android downloads"; else -> "Checking model downloads" }
        _state.update { it.copy(downloading = true, downloadStopping = control.stop.get(), jobStartedMs = if (sameBoot) parked!!.started else now,
            jobTrace = listOf(StudioJobEvent(0, initial)),
            stage = initial, progress = null, error = null, info = null) }
        watcher = viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.ATOMIC) {
            diagnostics.begin("Model downloads", _state.value)
            var outcome = "Download tracking finished"
            var freshScopeChecked = !recheckExplicitChoice
            try {
                if (recheckExplicitChoice) { transfers.abandonUnusableReceipt(selected); freshScopeChecked = true; unusablePark = false }
                val pendingTranslation = StudioTranslationModel.file in selected && transfers.hasPending(listOf(StudioTranslationModel.file))
                coroutineContext.ensureActive()
                var observeOnly = restore
                while (true) {
                    try {
                        val authorized = control.ticket?.let { transfers.exactMembers(it,selected) } ?: selected
                        transfers.fetch(authorized, continueOnly = observeOnly, replace = if (observeOnly) emptyMap() else replace,
                            issues = issues, checkStop = {
                                if (stop.get()) throw CancellationException("Explicit stop of selected model transfers")
                                control.deadline.get()?.let { throw it }
                            }, report = ::progress)
                        break
                    } catch (epoch: TrackerDeadline) {
                        observeOnly = true // never issue or repeat a request on foreground return
                        if (transfers.hasPending(selected)) awaitVisibleTracker(control, epoch, selected, wantsTranslation, issues)
                        else {
                            control.deadline.compareAndSet(epoch, null)
                            _state.update { if (it.downloadStopping) it else it.copy(info =
                                "Android has no pending model transfer. Review any missing files before retrying.") }
                        }
                    }
                }
                val translationDir = translationModelDir()
                if ((wantsTranslation || pendingTranslation) && savedTranslator.canCheckLocal(translationDir)) {
                    _state.update { it.copy(info = "Offline translator available. Tap Translate to check it and translate.",
                        translationModelReady = savedTranslator.isReady(translationDir), translationModelCanCheck = true, translationModelDamaged = false) }
                } else if (!wantsTranslation && missingModelFiles(_state.value).isEmpty()) {
                    _state.update { it.copy(info = "Model downloads finished. Installed files will be checked before transcription.") }
                }
            } catch (c: CancellationException) {
                outcome = "Download tracking stopped"
                if (!stop.get()) throw c
            } catch (e: Exception) {
                outcome = "Download failed: " + e.javaClass.simpleName
                if (e is StudioModelTransfer.ChangedScope) unusablePark = true
                _state.update { it.copy(error = e.message ?: "Model download failed.") }
            } finally {
                // Seal admission before checking the flag; don't accept a late tap after finalization.
                val requested = synchronized(downloadRequestLock) { activeDownloadControl = null; stop.get() }
                var interruptedStop: CancellationException? = null
                if (requested) {
                    try {
                        val observer = coroutineContext
                        if (!freshScopeChecked) throw StudioModelTransfer.ChangedScope()
                        val authorized = control.ticket?.let { transfers.exactMembers(it,selected) } ?: selected
                        val stopped = transfers.discardUnfinished(authorized, checking = { label ->
                            _state.update { it.copy(stage = label, progress = null,
                                jobTrace = it.recordJob(SystemClock.elapsedRealtime(), label)) }
                        }) { observer.ensureActive() }
                        outcome = if (stopped.discarded == 0 && stopped.kept == 0 && stopped.issue == null)
                            "No unfinished model transfers remained" else "Model downloads stopped"
                        val checked = when (stopped.kept) {
                            0 -> ""
                            1 -> " One model file was checked and kept."
                            else -> " " + stopped.kept + " model files were checked and kept."
                        }
                        _state.update { it.copy(info = outcome + "." + checked + " Installed model files and subtitles were kept.",
                            error = listOfNotNull(issues.first?.message,stopped.issue).distinct().takeIf { it.isNotEmpty() }?.joinToString(" ",prefix="Model downloads stopped. ")) }
                    } catch (c: CancellationException) {
                        outcome = "Model download stop interrupted"
                        interruptedStop = c
                        _state.update { it.copy(info = null, error = "The stop was interrupted. Reopen Studio to check the downloads.") }
                    } catch (e: Exception) {
                        outcome = "Model download stop not confirmed"
                        if (e is StudioModelTransfer.ChangedScope) unusablePark = true
                        _state.update { it.copy(info = null, error = e.message ?: "Could not confirm that downloads stopped.") }
                    }
                }
                try {
                    control.ticket?.let { transfers.retireIfSettled(it,selected) }
                } catch (e: Exception) {
                    _state.update { it.copy(error=e.message ?: "Could not close the saved download selection.") }
                }
                try { diagnostics.finish(outcome); refresh() } finally {
                    _state.update { current ->
                        val end = current.error?.let { "Stopped: " + it } ?: current.info ?: "Download tracking ended"
                        current.copy(downloading = false, downloadStopping = false, stage = "", progress = null,
                            jobTrace = current.recordJob(SystemClock.elapsedRealtime(), end))
                    }
                }
                interruptedStop?.let { throw it }
            }
        }
        return true
    }
    private fun progress(label: String, value: Float?) {
        val state = _state.value
        if (state.backgroundWork || state.downloading) diagnostics.phase(label)
        _state.update { current ->
            if (current.downloadStopping) return@update current
            current.copy(stage = label, progress = value?.takeIf(Float::isFinite)?.coerceIn(0f, 1f),
                jobTrace = if (current.backgroundWork || current.downloading)
                    current.recordJob(SystemClock.elapsedRealtime(), label) else current.jobTrace)
        }
    }
    fun start() {
        val selection = _state.value
        val p = selection.active?.takeUnless { it.mode.subtitleOnly } ?: return
        runWork("Preparing audio", background = true, pausable = true) { check ->
            val result = processProject(p, selection, check)
            _state.update { it.copy(info = result) }
        }
    }


    internal fun startClassicPreview() {
        val selection = _state.value
        val p = selection.active?.takeIf { it.mode == StudioMode.VIDEO || it.mode == StudioMode.AUDIO } ?: return
        if (selection.savedCues || store.hasCues(p.id)) return
        runWork("Preparing Classic preview audio", background = true, pausable = true) { check ->
            check(StudioClassicCt2.available) { "Classic preview is not included in this build." }
            val (wav, samples) = prepareProjectAudio(p, check)
            autoSaveVideoAudio(p, wav, check)
            check(samples in 1..480_000L) {
                "Classic CT2 Tiny preview needs a Japanese clip of 30 seconds or less. The audio was not trimmed."
            }
            progress("Verifying Classic Tiny model", null)
            val directory = StudioClassicPreviewAssets.prepare(ctx.filesDir, check) { fraction ->
                progress("Downloading Classic Tiny model", fraction)
            }
            check()
            progress("Transcribing Japanese · Classic CT2 Tiny", null)
            val pcm = StudioMedia.readWavWindow(wav, 0, samples.toInt())
            check(pcm.size.toLong() == samples) { "The saved audio could not be read completely." }
            val result = StudioClassicCt2.transcribeVerified(directory, pcm, check)
            check()
            if (result.incomplete) {
                _state.update { it.copy(info = "Classic preview ended without complete timing. No subtitles were saved; your audio is kept.") }
                return@runWork
            }
            if (result.cues.isEmpty()) {
                _state.update { it.copy(info = "Classic preview found no usable timed Japanese speech. No subtitles were saved.") }
                return@runWork
            }
            check(StudioClassicPreviewAssets.validCues(result.cues, samples)) {
                "Classic preview returned invalid cue boundaries. No subtitles were saved."
            }
            progress("Saving Classic preview subtitles", null)
            synchronized(store) {
                check(!store.hasCues(p.id)) { "This project already has subtitles. They were kept." }
                store.saveCues(p.id, result.cues, verify = true)
            }
            _state.update { if (it.active?.id == p.id) it.copy(cues = result.cues, mediaEditHistory = StudioMediaEditHistory(), savedCues = true,
                hasRawJapanese = false, info = "${result.cues.size} Classic preview subtitles ready.")
                else it }
        }
    }

    /** Actual Faster input planning only. Do not dispatch this to a Balanced/Tiny transcriber. */
    /** Debug-only Fast scene input diagnostic; never a normal preset or subtitle writer. */
    internal fun startClassicFastInputPlan(sensitivity: StudioClassicFastPlan.Sensitivity) {
        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val p = _state.value.active?.takeIf { it.mode == StudioMode.AUDIO || it.mode == StudioMode.VIDEO } ?: return
        runWork("Preparing Classic Fast audio", background = true, pausable = true) { check ->
            val wav = store.audioFile(p)
            if (!validAudio(p)) {
                val uri = Uri.parse(p.uri)
                check(store.fingerprint(uri) == p.fingerprint) { "The original file changed. Import it again." }
                StudioMedia.prepare(ctx, uri, p.track, wav, { progress("Extracting Fast input audio", it) }, check)
            }
            check()
            val samples = StudioMedia.wavSampleCount(wav)
            _state.update { if (it.active == p) it.copy(hasAudio = samples > 0) else it }
            check(samples in 1..StudioClassicFasterPlan.maxQaSamples) {
                "Classic Fast input QA accepts up to 2 minutes. Audio was not trimmed."
            }
            val sizeBefore = wav.length()
            val modifiedBefore = wav.lastModified()
            progress("Verifying Classic Fast speech detector", null)
            val first = StudioClassicSileroAssets.prepare(ctx.filesDir, check) {
                progress("Downloading Classic Fast speech detector", it)
            }
            progress("Finding Semantic scenes and independent Fast decoder inputs", null)
            val plan = StudioClassicFastPlan.prepare(samples,
                read = { at, count -> check(); StudioMedia.readWavWindow(wav, at, count) },
                firstVad = first, sensitivity = sensitivity, checkCancelled = check)
            check()
            check(_state.value.active == p && wav.isFile && wav.length() == sizeBefore &&
                wav.lastModified() == modifiedBefore) { "The audio changed during Fast input planning. Run the check again." }
            val seconds = String.format(java.util.Locale.ROOT, "%.2f", plan.retainedSamples / 16000.0)
            val label = sensitivity.name.lowercase(java.util.Locale.ROOT)
            _state.update { it.copy(info = "Fast ($label): ${plan.scenes.size} Semantic scenes, ${plan.windowCount} decoder windows, ${plan.batchCount} scene-local batches, $seconds s packed speech including scene overlap. No model inference or subtitles.") }
        }
    }

    /** Explicit debug-only Fast raw diagnostic for the selected project and profile.
     * Uses existing verified large-v2 only. FAS1 raw history is committed before
     * separate silence/timeline processing. No normal cue or SRT writer. */
    internal fun startClassicFastRawQa(sensitivity: StudioClassicFastPlan.Sensitivity) {
        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val p = _state.value.active?.takeIf { it.mode == StudioMode.AUDIO || it.mode == StudioMode.VIDEO } ?: return
        val gate = StudioFasterQaHistory.CommitGate()
        runWork("Preparing Classic Fast raw QA", background = true, pausable = true) { check ->
            check(fastQaGate.compareAndSet(null, gate))
            try {
                check()
                check(StudioClassicCt2.available) { "Native Fast QA is not included in this build." }
                val identity = StudioClassicFastProjectQa.Identity(p.id, p.fingerprint, p.track, p.mode.name)
                StudioClassicFastProjectQa.validateIdentity(identity)
                val uri = Uri.parse(p.uri)
                fun projectUnchanged() {
                    check()
                    check(_state.value.active == p && store.fingerprint(uri) == p.fingerprint) {
                        "The selected file changed. Keep the previous Fast diagnostic; import the file again."
                    }
                }
                fun resources() {
                    val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val memory = ActivityManager.MemoryInfo()
                    manager.getMemoryInfo(memory)
                    check(!memory.lowMemory && memory.availMem >= maxOf(memory.threshold, 4L * 1024 * 1024 * 1024)) {
                        "Not enough available memory for raw Fast QA. No large download was started."
                    }
                }
                projectUnchanged(); resources()
                val model = File(ctx.filesDir, "classic-preview-models/${StudioClassicBalancedModel.directoryName}")
                check(model.isDirectory && StudioClassicBalancedModel.assets.all {
                    val f = File(model, it.name); f.isFile && f.length() == it.bytes
                }) {
                    "Raw Fast QA needs the existing shared large-v2 cache. No large model download was started."
                }
                val wav = store.audioFile(p)
                if (!validAudio(p)) {
                    StudioMedia.prepare(ctx, uri, p.track, wav, { progress("Extracting Fast QA audio", it) }, check)
                }
                check()
                val samples = StudioMedia.wavSampleCount(wav)
                _state.update { if (it.active == p) it.copy(hasAudio = samples > 0) else it }
                check(samples in 1..StudioClassicFasterPlan.maxQaSamples) {
                    "Raw Fast QA accepts clips up to two minutes. Audio was not trimmed."
                }
                var secondDetector: File? = null
                val result = StudioClassicFastProjectQa.run(store.fastQaRoot(), identity, wav, samples, sensitivity,
                    read = { at, count -> check(); StudioMedia.readWavWindow(wav, at, count) },
                    firstVad = {
                        progress("Verifying Fast decoder-input speech detector", null)
                        val first = StudioClassicSileroAssets.prepare(ctx.filesDir, check) {
                            progress("Downloading Fast decoder-input speech detector", it)
                        }
                        progress("Finding Fast Semantic scenes and scene-local speech windows", null)
                        first
                    }, largeV2 = model, secondSilero = {
                        secondDetector ?: run {
                            progress("Verifying separate Stable-ts silence model", null)
                            val modelFile = StudioStableSileroAssets.prepare(ctx.filesDir, check) {
                                progress("Downloading separate Stable-ts silence model", it)
                            }
                            secondDetector = modelFile
                            progress("Fast raw QA · scene-local silence and regroup", null)
                            modelFile
                        }
                    }, gate = gate, currentProject = ::projectUnchanged, checkCancelled = check,
                    onScene = { index, count ->
                        check(); resources()
                        progress("Fast raw QA · native scene ${index + 1} of $count", null)
                    }, onCheckpoint = { report, final ->
                        val status = StudioClassicFastProjectQa.statusText(report)
                        _state.update { current ->
                            if (current.active == p) current.copy(fastQaStatus = status,
                                fastQaRawText = StudioClassicFastProjectQa.rawDisplay(report),
                                info = if (final) status else current.info) else current
                        }
                        if (!final) progress("Raw Fast checkpoint saved · timing pending (not subtitles)", null)
                    })
                check(!result.subtitleExportAllowed)
            } finally {
                fastQaGate.compareAndSet(gate, null)
            }
        }
    }

    /** Explicit QA action only; never a model picker, ordinary ASR job or subtitle writer. */
    internal fun startClassicFidelityTinyQa() {
        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val p = _state.value.active?.takeIf { it.mode == StudioMode.AUDIO || it.mode == StudioMode.VIDEO } ?: return
        val gate = StudioFasterQaHistory.CommitGate()
        runWork("Checking Fidelity Tiny QA assets", background = true, pausable = true) { check ->
            check(fidelityQaGate.compareAndSet(null, gate))
            try {
                val dir = File(ctx.filesDir, "fidelity-tiny-models")
                StudioFidelityProjectBridge.preflight(dir, check)
                StudioClassicFastProjectQa.validateIdentity(StudioClassicFastProjectQa.Identity(p.id, p.fingerprint, p.track, p.mode.name))
                val uri = Uri.parse(p.uri)
                fun current() {
                    check()
                    check(_state.value.active == p && store.fingerprint(uri) == p.fingerprint) {
                        "The selected source changed. The previous diagnostic was kept."
                    }
                }
                current()
                val wav = store.audioFile(p)
                if (!validAudio(p)) StudioMedia.prepare(ctx, uri, p.track, wav,
                    { progress("Preparing Fidelity Tiny QA audio", it) }, check)
                check()
                val samples = StudioMedia.wavSampleCount(wav)
                require(samples in 1..StudioClassicFidelityPlan.maxQaSamples) {
                    "Fidelity Tiny QA accepts up to two minutes. No audio was trimmed."
                }
                val audio = StudioMedia.readWavWindow(wav, 0, samples.toInt())
                check(audio.size.toLong() == samples)
                _state.update { if (it.active == p) it.copy(hasAudio = true) else it }
                progress("Running Fidelity Tiny diagnostic (not large-v2)", null)
                val report = StudioFidelityProjectBridge.run(dir, audio, check)
                current()
                check(StudioMedia.wavSampleCount(wav) == samples &&
                    StudioMedia.readWavWindow(wav, 0, samples.toInt()).contentEquals(audio)) {
                    "The prepared audio changed. The previous diagnostic was kept."
                }
                val result = StudioFidelityProjectHistory.publish(store.fidelityQaRoot(), p.id, report, check) { publish ->
                    gate.commit { current(); publish() }
                }
                _state.update { if (it.active == p) it.copy(fidelityTinyQa = result, info = result.status) else it }
            } finally {
                fidelityQaGate.compareAndSet(gate, null)
            }
        }
    }

    internal fun startClassicFasterInputPlan() {
        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val p = _state.value.active?.takeIf { it.mode == StudioMode.AUDIO || it.mode == StudioMode.VIDEO } ?: return
        runWork("Preparing Classic Faster audio", background = true, pausable = true) { check ->
            val wav = store.audioFile(p)
            if (!validAudio(p)) {
                val uri = Uri.parse(p.uri)
                check(store.fingerprint(uri) == p.fingerprint) { "The original file changed. Import it again." }
                StudioMedia.prepare(ctx, uri, p.track, wav, { progress("Extracting Faster input audio", it) }, check)
            }
            check()
            val samples = StudioMedia.wavSampleCount(wav)
            val sizeBefore = wav.length()
            val modifiedBefore = wav.lastModified()
            _state.update { if (it.active == p) it.copy(hasAudio = samples > 0) else it }
            val plan = StudioClassicFasterPlan.scan(samples, { consume ->
                progress("Verifying Faster speech detector", null)
                val silero = StudioClassicSileroAssets.prepare(ctx.filesDir, check) {
                    progress("Downloading Faster speech detector", it)
                }
                progress("Preparing Faster decoder windows", null)
                StudioSileroV6Ort.scan(silero, samples,
                    read = { at,count -> check(); StudioMedia.readWavWindow(wav, at, count) },
                    checkCancelled = check, consume = consume)
            }, check) { fraction -> progress("Preparing Faster decoder windows", fraction) }
            check()
            check(wav.isFile && wav.length() == sizeBefore && wav.lastModified() == modifiedBefore) {
                "The audio changed during Faster input planning. Run the check again."
            }
            val seconds = String.format(java.util.Locale.ROOT, "%.2f", plan.retainedSamples / 16_000.0)
            fun counted(n: Int, noun: String, plural: String) = "$n " + if (n == 1) noun else plural
            val summary = if (plan.windows.isEmpty()) "No speech detected. No decoder windows."
                else "${seconds}s retained · " + counted(plan.windows.size, "decoder window", "decoder windows") +
                    " · " + counted(plan.batches.size, "batch", "batches") + "."
            val message = "Classic Faster input check: $summary No transcription ran; subtitles were not changed."
            _state.update { if (it.active == p) it.copy(info = message) else it }
        }
    }

    /** Debug-only raw Faster QA for the selected real media project. No standard cue or export writer. */
    internal fun startClassicFasterRawQa() {
        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val p = _state.value.active?.takeIf { it.mode == StudioMode.AUDIO || it.mode == StudioMode.VIDEO } ?: return
        val gate = StudioFasterQaHistory.CommitGate()
        runWork("Preparing Classic Faster raw QA", background = true, pausable = true) { check ->
            check(fasterQaGate.compareAndSet(null, gate))
            try {
                check()
                check(StudioClassicCt2.available) { "Native Faster QA is not included in this build." }
                fun resources() {
                    val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    val memory = ActivityManager.MemoryInfo()
                    manager.getMemoryInfo(memory)
                    // Conservative QA floor based on prior measured host peak, not claimed Android performance.
                    check(!memory.lowMemory && memory.availMem >= maxOf(memory.threshold, 4L * 1024 * 1024 * 1024)) {
                        "Not enough available memory for raw Faster QA. No large download was started."
                    }
                }
                resources()
                val model = File(ctx.filesDir, "classic-preview-models/${StudioClassicBalancedModel.directoryName}")
                check(model.isDirectory && StudioClassicBalancedModel.assets.all {
                    val f = File(model, it.name); f.isFile && f.length() == it.bytes
                }) {
                    "Raw Faster QA needs the existing shared large-v2 cache. No large model download was started."
                }
                // The native QA boundary checks the exact entire SHA-256 manifest under its read lease.
                val wav = store.audioFile(p)
                if (!validAudio(p)) {
                    val uri = Uri.parse(p.uri)
                    check(store.fingerprint(uri) == p.fingerprint) { "The original file changed. Import it again." }
                    StudioMedia.prepare(ctx, uri, p.track, wav, { progress("Extracting Faster QA audio", it) }, check)
                }
                check()
                val samples = StudioMedia.wavSampleCount(wav)
                _state.update { if (it.active == p) it.copy(hasAudio = samples > 0) else it }
                check(samples in 1..StudioClassicFasterPlan.maxQaSamples) {
                    "Raw Faster QA accepts clips up to two minutes. Audio was not trimmed."
                }
                val sizeBefore = wav.length()
                val modifiedBefore = wav.lastModified()
                fun projectUnchanged() {
                    check(_state.value.active == p && wav.isFile &&
                        wav.length() == sizeBefore && wav.lastModified() == modifiedBefore) {
                        "The project audio changed. No new QA checkpoint was saved."
                    }
                }
                progress("Verifying Faster decoder-input speech detector", null)
                val first = StudioClassicSileroAssets.prepare(ctx.filesDir, check) {
                    progress("Downloading Faster decoder-input speech detector", it)
                }
                check(); resources()
                progress("Faster raw QA · pinned input speech plan and native batch", null)
                val source = StudioClassicFasterQa.decodeSourceQa(samples,
                    read = { at, count -> check(); StudioMedia.readWavWindow(wav, at, count) },
                    firstVad = first, largeV2 = model, checkCancelled = check)
                check(); projectUnchanged()
                fun checkpoint(report: StudioFasterQaHistory.Report, final: Boolean) {
                    progress(if (final) "Saving Faster QA status (not subtitles)" else "Keeping raw Faster QA checkpoint (not subtitles)", null)
                    synchronized(store) {
                        projectUnchanged()
                        store.saveFasterQa(report, gate, check)
                        _state.update { current ->
                            if (current.active == p) current.copy(fasterQaStatus = report.statusText,
                                fasterQaRawText = report.rawDisplay,
                                info = if (final) report.statusText else current.info)
                            else current
                        }
                    }
                }
                // Save actual raw bytes / Japanese before later silence processing. Cancellation
                // or failure after this point keeps an explicitly pending raw QA checkpoint.
                if (source.raw != null) checkpoint(StudioFasterQaHistory.fromSource(p.id, source,
                    StudioFasterQaHistory.Phase.RAW_CAPTURED), false)
                check()
                val result = StudioClassicFasterQa.finishSourceQa(source, secondSilero = {
                    progress("Verifying separate Stable-ts silence model", null)
                    val second = StudioStableSileroAssets.prepare(ctx.filesDir, check) {
                        progress("Downloading separate Stable-ts silence model", it)
                    }
                    progress("Faster raw QA · original-time silence and regroup", null)
                    second
                }, checkCancelled = check)
                check(!result.subtitleExportAllowed)
                check()
                checkpoint(StudioFasterQaHistory.fromDiagnostic(p.id, result), true)
            } finally {
                fasterQaGate.compareAndSet(gate, null)
            }
        }
    }

    /** Separate explicitly confirmed experimental routes. They do not change presets or batch jobs. */
    internal fun startClassicLongPreview() = startClassicSpeechPreview(balanced = false)

    /** QA branch only. Never offer the unverified large-v2 route in a release build. */
    internal fun startClassicBalancedPreview() {
        if ((ctx.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        startClassicSpeechPreview(balanced = true)
    }

    private fun startClassicSpeechPreview(balanced: Boolean) {
        val selected = _state.value
        val p = selected.active?.takeIf { it.mode == StudioMode.VIDEO || it.mode == StudioMode.AUDIO } ?: return
        val rev = synchronized(store) {
            if (selected.savedCues || store.hasCues(p.id)) return
            revisions[p.id] ?: 0L
        }
        val gate = java.util.concurrent.atomic.AtomicInteger(0) // pending=0, cancelled=1, committing=2
        val title = if (balanced) "Classic Balanced QA" else "Classic long preview"
        runWork("Preparing $title audio", background = true, pausable = true) { check ->
            check(classicLongPreviewGate.compareAndSet(null, gate))
            try {
                check()
                check(StudioClassicCt2.available) { "Classic preview is not included in this build." }
                val (wav, samples) = prepareProjectAudio(p, check)
                autoSaveVideoAudio(p, wav, check)
                check(if (balanced) samples in 1L..1_920_000L else samples in 480_001L..1_920_000L) {
                    if (balanced) "Classic Balanced QA accepts Japanese clips up to 2 minutes. Your audio was not trimmed."
                    else "Classic long preview needs a Japanese clip over 30 seconds and no longer than 2 minutes. Your audio was not trimmed."
                }
                val sizeBefore = wav.length()
                val modifiedBefore = wav.lastModified()
                val cues = if (balanced) {
                    val read: (Long, Int) -> FloatArray = { at, count ->
                        check()
                        StudioMedia.readWavWindow(wav, at, count)
                    }
                    val result = StudioClassicBalancedJob.run(samples, read,
                        scan = { consume ->
                            progress("Verifying Classic speech detection model", null)
                            val silero = StudioClassicSileroAssets.prepare(ctx.filesDir, check) {
                                progress("Downloading Classic speech detection model", it)
                            }
                            progress("Detecting speech · Silero", null)
                            StudioSileroV6Ort.scan(silero, samples, read, checkCancelled = check, consume = consume)
                        },
                        prepareBalanced = {
                            StudioClassicPreviewAssets.prepareBalancedForQa(ctx.filesDir, check) {
                                progress("Downloading Classic Balanced large-v2 model", it)
                            }
                        },
                        checkResources = {
                            val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                            val memory = ActivityManager.MemoryInfo()
                            manager.getMemoryInfo(memory)
                            StudioClassicBalancedJob.requireMemory(memory.availMem, memory.threshold, memory.lowMemory)
                        },
                        checkCancelled = check, onStage = ::progress)
                    if (result.status != StudioClassicBalancedMultiTrial.Status.COMPLETE) {
                        val message = when {
                            result.status == StudioClassicBalancedMultiTrial.Status.NO_MAPPED_SPEECH ->
                                "No speech was detected by this QA route. Your audio was kept."
                            result.reason == StudioClassicBalancedMultiTrial.Reason.UNALIGNED_EXTENT ||
                                result.reason == StudioClassicBalancedMultiTrial.Reason.SUBSTRIDE ->
                                "Balanced QA cannot preserve this exact speech extent yet. Audio kept; no subtitles saved."
                            else -> "Classic Balanced QA stopped with incomplete timing. Audio kept; no subtitles saved."
                        }
                        _state.update { if (it.active == p) it.copy(info = message) else it }
                        return@runWork
                    }
                    result.cues
                } else {
                    progress("Verifying Classic Tiny model", null)
                    val tiny = StudioClassicPreviewAssets.prepare(ctx.filesDir, check) {
                        progress("Downloading Classic Tiny model", it)
                    }
                    progress("Verifying Classic speech detection model", null)
                    val silero = StudioClassicSileroAssets.prepare(ctx.filesDir, check) {
                        progress("Downloading Classic speech detection model", it)
                    }
                    check()
                    progress("Transcribing Japanese · Classic long preview", null)
                    StudioClassicLongEngine.recognize(wav, tiny, silero, check) { label, fraction -> progress(label, fraction) }
                }
                check()
                if (cues.isEmpty()) {
                    _state.update { if (it.active == p) it.copy(info = "No complete timed Japanese cues were returned. Your audio was kept.") else it }
                    return@runWork
                }
                check(StudioClassicPreviewAssets.validCues(cues, samples)) {
                    "Classic long preview returned invalid cue boundaries. No subtitles were saved."
                }
                progress("Saving $title subtitles", null)
                synchronized(store) {
                    check(_state.value.active == p && (revisions[p.id] ?: 0L) == rev && !store.hasCues(p.id)) {
                        "The project or its subtitles changed. Existing subtitles were kept."
                    }
                    check(wav.isFile && wav.length() == sizeBefore && wav.lastModified() == modifiedBefore) {
                        "The saved audio changed while processing. No subtitles were saved."
                    }
                    if (!gate.compareAndSet(0, 2)) throw CancellationException("Classic preview cancelled before saving.")
                    store.saveCues(p.id, cues, verify = true)
                    _state.update { current ->
                        if (current.active == p) current.copy(cues = cues, mediaEditHistory = StudioMediaEditHistory(), savedCues = true, hasRawJapanese = false,
                            englishStale = current.englishTrack?.matches(cues) == false,
                            info = "${cues.size} $title subtitles ready.") else current
                    }
                }
            } finally {
                classicLongPreviewGate.compareAndSet(gate, null)
            }
        }
    }

    private fun prepareProjectAudio(p: StudioProject, check: () -> Unit): Pair<File, Long> {
        check()
        val out = store.audioFile(p)
        val reusable = validAudio(p)
        diagnostics.note(if (reusable) "Using completed recovery audio" else "Preparing new audio")
        if (!reusable) {
            val uri = Uri.parse(p.uri)
            check(store.fingerprint(uri) == p.fingerprint) { "The original file changed. Import it again to make a new project." }
            StudioMedia.prepare(ctx, uri, p.track, out, { progress("Extracting audio", it) }, check)
        }
        val samples = StudioMedia.wavSampleCount(out)
        check(samples > 0) { "Audio extraction did not produce a complete file." }
        diagnostics.note("Normalized audio: " + debugElapsed(samples * 1000 / 16000))
        _state.update { if (it.active?.id == p.id) it.copy(hasAudio = true) else it }
        return out to samples
    }

    // AUDIO and subtitle import never publish a second public copy of an input.
    // EXTRACT's legacy receipt ID is retained; VIDEO uses the same source revision/track key.
    private fun audioReceiptKey(p: StudioProject): String = if (p.mode == StudioMode.EXTRACT) p.id
        else sha256(p.fingerprint + ":" + p.track + ":" + StudioMode.EXTRACT.name)

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun publishProjectAudio(p: StudioProject, out: File, check: () -> Unit): String {
        progress("Saving extracted WAV", null)
        val export = checkNotNull(automaticAudio).save(audioReceiptKey(p), out, p.title, check) { fraction ->
            progress("Saving extracted WAV", fraction)
        }
        _state.update { if (it.active?.id == p.id) it.copy(savedExtractedWav = export.name, audioSaveWarning = null) else it }
        return if (export.reused) "Already saved in Music/Studio Subtitle: " + export.name
            else "Saved to Music/Studio Subtitle: " + export.name
    }

    private fun autoSaveVideoAudio(p: StudioProject, out: File, check: () -> Unit) {
        if (p.mode != StudioMode.VIDEO || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        try {
            if (checkNotNull(automaticAudio).shouldAutoSave(audioReceiptKey(p))) publishProjectAudio(p, out, check)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (e: Exception) {
            // Failure of the optional public copy must not throw away a sound checkpoint
            // or prevent transcription. The separate Save button can retry without ASR.
            diagnostics.note("Automatic WAV save failed: " + e.javaClass.simpleName)
            _state.update { if (it.active?.id == p.id)
                it.copy(audioSaveWarning = "Audio is kept for recovery, but wasn't saved to Music. Tap Save WAV to retry, or choose a folder in Export.")
                else it }
        }
    }

    private suspend fun processProject(p: StudioProject, selection: StudioState, check: () -> Unit): String {
        _state.update { it.copy(liveTranscript = if (p.mode == StudioMode.EXTRACT) null else StudioLiveTranscript(p.title)) }
        val (out, samples) = prepareProjectAudio(p, check)
        if (p.mode == StudioMode.EXTRACT) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
                return "Audio is ready. Use Save WAV to choose where to store it."
            return publishProjectAudio(p, out, check)
        }
        autoSaveVideoAudio(p, out, check)
        return StudioSpeechFiles.withModels(ctx.cacheDir,store.models,store.legacyModels,selectedSpeechFiles(selection),check,::progress) { dir, current ->
            recognizeProject(p,selection,check,out,samples,dir,current)
        }
    }

    private suspend fun recognizeProject(p: StudioProject, selection: StudioState, check: () -> Unit, out: File,
        samples: Long, readyDir: File, current: () -> Unit): String {
        val passes = listOf(selection.preset to selection.sensitivity) +
            listOfNotNull(selection.secondPreset?.let { it to selection.secondSensitivity })
        val sceneRanges = if (passes.none { it.first.usesWhisperSeg }) null
        else if (selection.auditokScenes) {
            progress("Finding Auditok silence scenes", null)
            val startedNs = pauseGate.activeTimeNs()
            val gated = {
                check()
                check(pauseGate.activeTimeNs() - startedNs <= 5L * 60 * 1_000_000_000L) {
                    "Auditok scene analysis took too long. Choose fixed windows or split the source."
                }
            }
            val duration = samples.toDouble().coerceAtLeast(1.0)
            var passOneReported = -1f
            var passTwoReported = -.05f
            val scenes = StudioAuditokScenes.detectPcm(samples, read = { start, count ->
                val audio = StudioMedia.readWavWindow(out, start, count)
                ShortArray(audio.size) { (audio[it] * 32767f).toInt().toShort() }
            }, checkCancelled = gated, onRead = { offset, config ->
                val fraction = (offset / duration).toFloat().coerceIn(0f, 1f)
                if (config.energy == 32 && fraction - passOneReported >= .04f) {
                    passOneReported = fraction
                    progress("Finding Auditok chapters", .5f * fraction)
                } else if (config.energy != 32 && fraction >= passTwoReported + .04f) {
                    passTwoReported = fraction
                    progress("Splitting long Auditok chapters", .5f + .5f * fraction)
                }
            })
            diagnostics.note("Auditok scenes: ${scenes.ranges.size}; ${scenes.coarse} chapters, ${scenes.fine} fine pieces, ${scenes.fixed} fixed fallback pieces")
            scenes.ranges
        } else if (selection.semanticScenes) {
            progress("Finding Semantic scenes", null)
            val points = StudioSemanticScenes.pointsFor(samples)
            check(points <= WardTileCache.MAX_POINTS) {
                "This audio exceeds the exact Semantic limit. Split it or choose fixed windows."
            }
            val cache = if (points > StudioSemanticWard.MAX_POINTS) {
                val androidMemory = ActivityManager.MemoryInfo()
                val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                manager.getMemoryInfo(androidMemory)
                val runtime = Runtime.getRuntime()
                val heapHeadroom = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                check(!androidMemory.lowMemory && heapHeadroom >= 160L * 1024 * 1024) {
                    "Not enough memory for this long Semantic analysis. Try fixed windows."
                }
                File(ctx.cacheDir, "studio-semantic-ward").also { directory ->
                    check(directory.isDirectory || directory.mkdirs()) { "Could not prepare Semantic storage." }
                    // Only old private scratch files from stopped runs; never touch shared storage.
                    val oldest = System.currentTimeMillis() - 6L * 3600 * 1000
                    directory.listFiles()?.filter { it.isFile && it.name.startsWith("studio-ward-") &&
                        it.name.endsWith(".scratch") && it.lastModified() < oldest }?.forEach { it.delete() }
                }
            } else null
            val analysisStartNs = pauseGate.activeTimeNs()
            val gated = {
                check()
                check(pauseGate.activeTimeNs() - analysisStartNs <= 5L * 60 * 1_000_000_000L) {
                    "Semantic scene analysis took too long. Choose fixed windows or split the source."
                }
            }
            val scenes = StudioSemanticScenes.detect(samples,
                { start, count -> StudioMedia.readWavWindow(out, start, count) },
                minimum = 12.0, maximum = 48.0, checkCancelled = gated, cacheDir = cache)
            StudioSemanticWavRanges.padded(scenes, samples).also { ranges ->
                check(ranges.isNotEmpty()) { "Semantic returned no usable scenes. Choose fixed windows to retry." }
                diagnostics.note("Semantic scenes: " + ranges.size)
            }
        } else null
        var rawFirst = emptyList<Cue>()
        var fallbackTotal = 0
        var whisperTimingFailures = 0
        suspend fun runPass(index: Int): List<Cue> {
            val (preset, sensitivity) = passes[index]
            val pass = if (passes.size == 2) " · Pass " + (index + 1) + " of 2" else ""
            progress("Preparing speech engine" + pass, null)
            var previousPhase: NativeSpeechPhase? = null
            var part = ""
            var lastFraction: Float? = null
            fun showPhase(phase: NativeSpeechPhase) {
                val label = when (phase) {
                    NativeSpeechPhase.DETECT -> "Detecting speech · " + preset.detectorLabel
                    NativeSpeechPhase.LOAD_MODEL -> "Loading " + preset.label
                    NativeSpeechPhase.RECOGNIZE -> "Transcribing Japanese speech"
                    NativeSpeechPhase.ALIGN -> "Aligning Japanese subtitles"
                    NativeSpeechPhase.WHISPER_TIMING -> "Refining cue starts · Whisper Small"
                }
                progress(label + part + pass, lastFraction)
            }
            return NativeAsr.transcribe(out, File(readyDir, preset.model.name), {}, check,
                recipe = preset.recipe, sensitivity = sensitivity, chronosDropNonverbal = selection.chronosDropNonverbal,
                whisperSegModel = StudioModels.whisperSeg.takeIf { preset.usesWhisperSeg }?.let {
                    File(readyDir, it.name)
                },
                whisperSegRanges = sceneRanges?.takeIf { preset.usesWhisperSeg },
                onRawCues = if (index == 0) ({ rawFirst = it }) else null,
                onRecognized = if (index == 0) ({ newCues ->
                    _state.update { current -> current.copy(liveTranscript = current.liveTranscript?.append(newCues)) }
                }) else null,
                alignerModel = chronosTimingModel(preset, selection.chronosAlign)?.let {
                    File(readyDir, it.name)
                },
                timerModel = chronosWhisperTimingModel(preset, selection.chronosWhisperTiming)?.let {
                    File(readyDir, it.name)
                },
                canLoadWhisperTimer = {
                    val memory = ActivityManager.MemoryInfo()
                    val manager = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
                    manager.getMemoryInfo(memory)
                    // Native timer host smoke reached ~873 MiB RSS. Leave additional margin;
                    // this is a conservative guard, not a handset performance guarantee.
                    val ready = !memory.lowMemory && memory.availMem >= maxOf(memory.threshold, 1280L * 1024 * 1024)
                    if (!ready) diagnostics.note("Whisper timing skipped: device has low available memory; kept existing times.")
                    ready
                },
                onWhisperTiming = { moved, failed, total ->
                    whisperTimingFailures += failed
                    val resultLabel = if (selection.chronosAlign) "groups refined or split" else "starts refined"
                    diagnostics.note("Whisper timing: $moved/$total $resultLabel; $failed timing errors")
                },
                onAlignment = { aligned, total ->
                    fallbackTotal += total - aligned
                    diagnostics.note("Japanese timing: $aligned/$total aligned; ${total - aligned} kept speech-group timing")
                },
                onPhase = { phase, fraction ->
                    if (previousPhase != phase) { part = ""; previousPhase = phase }
                    lastFraction = fraction?.takeIf { it > 0f }
                    showPhase(phase)
                },
                onUnit = { phase, index, total ->
                    if (previousPhase != phase) lastFraction = null
                    previousPhase = phase
                    part = when (phase) {
                        NativeSpeechPhase.DETECT -> " · Window $index/$total"
                        NativeSpeechPhase.ALIGN, NativeSpeechPhase.WHISPER_TIMING -> " · Cue $index/$total"
                        else -> " · Chunk $index/$total"
                    }
                    showPhase(phase)
                })
        }
        current()
        val first = runPass(0)
        val cues = if (passes.size == 1) first else {
            check()
            current()
            val second = runPass(1)
            check()
            progress("Merging passes · " + selection.mergeStrategy.id, null)
            EnsembleMerge.merge(first, second, selection.mergeStrategy).cues
        }
        check()
        current()
        if (cues.isEmpty()) {
            studioEmptyMediaProblem(rawFirst.isNotEmpty(), store.hasMediaResult(p.id))?.let { error(it) }
        }
        progress("Saving subtitles", null)
        synchronized(store) {
            store.saveMediaResult(p.id, cues, rawFirst, current)
            // An autosave queued for the previous edit revision must not write into the new result.
            revisions[p.id] = (revisions[p.id] ?: 0L) + 1L
            _state.update { if (it.active?.id == p.id) it.copy(cues = cues, mediaEditHistory = StudioMediaEditHistory(), savedCues = true, hasRawJapanese = rawFirst.isNotEmpty(),
                englishStale = it.englishTrack?.matches(cues) == false) else it }
        }
        return if (cues.isEmpty()) {
            "No lines remained after cleanup. Raw Japanese SRT is available."
        } else {
            val timing = when {
                fallbackTotal == 0 -> ""
                selection.chronosWhisperTiming -> " $fallbackTotal cues had no usable alignment and were not split."
                else -> " $fallbackTotal cues kept speech-group timing across the selected passes."
            }
            val timer = if (whisperTimingFailures > 0)
                " Whisper timing was unavailable for $whisperTimingFailures cues; available alignment or speech-group timing was kept." else ""
            cues.size.toString() + " subtitles ready." + timing + timer
        }
    }

    internal fun addBatchFiles(mode: StudioQueueMode, files: List<Uri>) {
        if (files.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            var added = 0
            for (uri in files.distinct()) {
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    queue.enqueue(uri, store.sourceTitle(uri), mode)
                }.onSuccess { added++ }
            }
            _state.update { it.copy(error = if (added == files.distinct().size) null
                else "Some files could not be added. Pick files Android can grant persistent access to.") }
        }
    }

    fun retryBatch(id: String) {
        viewModelScope.launch(Dispatchers.IO) { queue.retry(id) }
    }

    fun removeBatch(id: String) {
        viewModelScope.launch(Dispatchers.IO) { queue.remove(id) }
    }

    fun openProjectById(id: String) {
        _state.value.projects.firstOrNull { it.id == id }?.let(::open)
    }

    fun togglePause() = pauseGate.toggle()

    fun pauseBatchAfterCurrent() {
        _state.update { if (it.queueActive) it.copy(queuePauseRequested = !it.queuePauseRequested) else it }
    }

    private suspend fun projectForQueue(item: StudioQueueEntry): StudioProject {
        val mode = if (item.mode == StudioQueueMode.VIDEO) StudioMode.VIDEO else StudioMode.AUDIO
        val bound = item.recoveryProjectId
        if (bound != null) {
            // Never guess by filename or URI alone. Multiple revisions at one URI are distinct
            // projects. Check the binding before reading any tracks or the private recovery WAV.
            store.projects().firstOrNull {
                it.id == bound && it.uri == item.uri.toString() && it.mode == mode && it.track >= 0 &&
                    sha256(it.fingerprint + ":" + it.track + ":" + it.mode.name) == bound
            }?.let { return it }
        }
        val track = StudioMedia.audioTracks(ctx, item.uri).firstOrNull() ?: error("No supported audio track in this file.")
        val key = store.fingerprint(item.uri)
        val id = sha256(key + ":" + track.index + ":" + mode.name)
        check(bound == null || bound == id) { "The queued file changed. Add it again to start a new project." }
        val project = StudioProject(id, item.uri.toString(), item.title, track.index, mode, key, System.currentTimeMillis())
        store.save(project, verify = true)
        queue.bindProject(item.id, id)
        return project
    }

    fun runBatch() {
        val selection = _state.value
        if (batchEntries.value.none { it.status == StudioQueueStatus.QUEUED }) return
        if (missingModelFiles(selection).isNotEmpty()) {
            val repair = missingModelFiles(selection).any { speechState(it)==StudioSpeechFiles.State.DAMAGED }
            _state.update { it.copy(error = if (repair) "Repair the damaged speech models in Pipeline or restore a verified backup. Your queued files were kept."
                else "Download the selected speech models in Pipeline first.") }
            return
        }
        runWork("Starting batch queue", background = true, pausable = true) { check ->
            _state.update { it.copy(queueActive = true, queuePauseRequested = false) }
            var completed = 0
            var failed = 0
            try {
                while (!_state.value.queuePauseRequested) {
                    check()
                    if (_state.value.queuePauseRequested) break
                    val item = withContext(NonCancellable) { queue.claimNext() } ?: break
                    try {
                        check()
                        _state.update { it.copy(liveTranscript = null) }
                        progress("Opening queued media", null)
                        val project = projectForQueue(item)
                        // Saved edits are never rerun. With no saved result, prepareProjectAudio
                        // uses the valid recovery WAV or rechecks the exact original fingerprint.
                        if (!store.hasMediaResult(project.id)) processProject(project, selection, check)
                        queue.complete(item.id, project.id)
                        completed++
                        progress("Queued item complete", null)
                        refresh()
                    } catch (c: CancellationException) {
                        withContext(NonCancellable) { queue.interrupt(item.id) }
                        throw c
                    } catch (e: Exception) {
                        diagnostics.note("Queued item failed: " + e.javaClass.simpleName)
                        queue.fail(item.id, e.message ?: "Could not transcribe this file.")
                        failed++
                        progress("Queued item failed", null)
                    } catch (e: LinkageError) {
                        queue.fail(item.id, "The native engine could not load. Install the ARM64 APK.")
                        throw e
                    }
                }
                val label = if (_state.value.queuePauseRequested) "Queue paused after the file" else "Batch finished"
                _state.update { it.copy(info = "$label · $completed finished, $failed failed") }
            } finally {
                _state.update { it.copy(queueActive = false, queuePauseRequested = false) }
            }
        }
    }

    fun cancel() {
        classicLongPreviewGate.get()?.compareAndSet(0, 1)
        fasterQaGate.get()?.cancel()
        fastQaGate.get()?.cancel()
        fidelityQaGate.get()?.cancel()
        pauseGate.stop { work?.cancel() }
    }
    /** Null means the proposal was accepted by the recovery UI, not that a file has been saved. */
    fun submitSubtitleCue(id: String, index: Int, expected: Cue, text: String): String? {
        val current = _state.value
        if (current.active?.id != id || !current.active.mode.subtitleOnly ||
            current.running || current.downloading || current.savingSubtitleCue) {
            return "The subtitle project is busy or has changed. Try again."
        }
        val proposed = try { proposeStudioSubtitleEdit(current.cues, index, expected, text) }
            catch (e: StudioSubtitleEditRejected) { return e.message ?: "The cue could not be edited." }
        writeMediaEdit(StudioMediaEdit(id, proposed, StudioMediaEditPhase.WRITING), current.cues)
        return null
    }
    /** Only verified disk state is published as cues/English freshness. The pending draft is separate. */
    fun updateCues(cues: List<Cue>) = changeMediaCues(cues, StudioMediaEditAction.CHANGE)
    fun undoMediaEdit(): Boolean = _state.value.mediaEditHistory.undo.lastOrNull()?.let {
        changeMediaCues(it, StudioMediaEditAction.UNDO)
    } ?: false
    fun redoMediaEdit(): Boolean = _state.value.mediaEditHistory.redo.lastOrNull()?.let {
        changeMediaCues(it, StudioMediaEditAction.REDO)
    } ?: false
    private fun changeMediaCues(cues: List<Cue>, action: StudioMediaEditAction): Boolean {
        val state = _state.value
        val p = state.active ?: return false
        if (p.mode !in setOf(StudioMode.VIDEO, StudioMode.AUDIO) || !state.savedCues ||
            state.running || state.savingSubtitleCue) return false
        if (state.cues == cues) return true
        revisions[p.id] = (revisions[p.id] ?: 0L) + 1L
        writeMediaEdit(StudioMediaEdit(p.id, cues.toList(), StudioMediaEditPhase.WRITING, action = action), state.cues)
        return true
    }
    fun retryMediaEdit() {
        val state = _state.value
        val edit = state.mediaEdit ?: return
        if (state.active?.id != edit.id || edit.phase != StudioMediaEditPhase.MEMORY_RETRY &&
            edit.phase != StudioMediaEditPhase.DURABLE_RETRY) return
        writeMediaEdit(edit, state.cues)
    }
    private fun writeMediaEdit(edit: StudioMediaEdit, previous: List<Cue>) {
        val subtitleOnly = _state.value.active?.mode?.subtitleOnly == true
        val started = SystemClock.elapsedRealtime()
        _state.update { it.copy(savingSubtitleCue = true, mediaEdit = edit.copy(phase = StudioMediaEditPhase.WRITING,
            couldNotDiscard = false)) }
        viewModelScope.launch(Dispatchers.IO) {
            var durable = edit.phase == StudioMediaEditPhase.DURABLE_RETRY
            val failure = try {
                synchronized(store) {
                    if (!durable) {
                        store.recordMediaDraft(edit.id, previous, edit.proposed)
                        durable = true
                    }
                    val confirmed = commitStudioEditIfCurrent(store.loadCues(edit.id), previous, edit.proposed) {
                        store.saveCues(edit.id, it, verify = true)
                    }
                    if (!confirmed) return@synchronized StudioMediaEditPhase.CONFLICT
                    // If cleanup fails, readMediaDraft recognizes the already-committed exact target.
                    runCatching { store.clearMediaDraft(edit.id) }
                    null
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val op = if (subtitleOnly) StudioLocalOperation.SAVE_SRT_EDIT else StudioLocalOperation.SAVE_MEDIA_EDITS
                diagnostics.localFailure(op, SystemClock.elapsedRealtime() - started, e)
                if (durable) StudioMediaEditPhase.DURABLE_RETRY else StudioMediaEditPhase.MEMORY_RETRY
            }
            _state.update { state ->
                if (state.active?.id != edit.id) state
                else if (failure != null) state.copy(mediaEdit = edit.copy(phase = failure, couldNotDiscard = false))
                else state.copy(cues = edit.proposed, englishStale = state.englishTrack?.matches(edit.proposed) == false,
                    savingSubtitleCue = false, mediaEdit = null,
                    mediaEditHistory = if (subtitleOnly) state.mediaEditHistory
                        else state.mediaEditHistory.committed(edit.action, previous, edit.proposed))
            }
        }
    }
    fun discardMediaEdit() {
        val state = _state.value
        val edit = state.mediaEdit ?: return
        if (state.active?.id != edit.id || edit.phase == StudioMediaEditPhase.WRITING) return
        val started = SystemClock.elapsedRealtime()
        _state.update { it.copy(mediaEdit = edit.copy(phase = StudioMediaEditPhase.WRITING, couldNotDiscard = false)) }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val confirmed = synchronized(store) {
                    val rows = store.loadCues(edit.id)
                    store.clearMediaDraft(edit.id)
                    rows
                }
                _state.update { if (it.active?.id != edit.id) it else it.copy(mediaEdit = null, savingSubtitleCue = false,
                    cues = confirmed, englishStale = it.englishTrack?.matches(confirmed) == false,
                    mediaEditHistory = if (confirmed == it.cues) it.mediaEditHistory else StudioMediaEditHistory()) }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val op = if (state.active?.mode?.subtitleOnly == true) StudioLocalOperation.DISCARD_SRT_EDIT
                    else StudioLocalOperation.DISCARD_MEDIA_EDIT
                diagnostics.localFailure(op, SystemClock.elapsedRealtime() - started, e)
                _state.update { if (it.active?.id != edit.id) it else it.copy(mediaEdit = edit.copy(couldNotDiscard = true)) }
            }
        }
    }
    private fun recoveryRevisionFor(id: String, japanese: List<Cue>, issue: StudioEnglishIssue): String? =
        when (issue) {
            StudioEnglishIssue.UNREADABLE, StudioEnglishIssue.COPIES, StudioEnglishIssue.SAVE_UNVERIFIED ->
                store.recoverableEnglish(id, japanese)?.revision
            else -> null
        }

    /** A transient snackbar is not a protection state. Keep actions locked until an explicit,
     * read-only retry has recovered a complete saved copy. Never log exception text or a path. */
    private inline fun <T> protectEnglish(id: String, action: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        try { return action() } catch (e: StudioEnglishFileProblem) {
            diagnostics.localFailure(StudioLocalOperation.READ_ENGLISH, SystemClock.elapsedRealtime() - start, e)
            val source = _state.value.takeIf { it.active?.id == id }?.cues
            val recovery = source?.let { recoveryRevisionFor(id, it, e.issue) }
            _state.update { current ->
                if (current.active?.id != id) current else {
                    val last = if (current.englishTrack != null && current.englishFileRevision != null)
                        StudioDiskEnglish(current.englishTrack, current.englishFileRevision) else current.englishLastOpened
                    current.copy(englishIssue = e.issue, englishRecoveryRevision = recovery, englishLastOpened = last,
                        englishFileRevision = null, englishTrack = null, englishStale = false)
                }
            }
            throw e
        }
    }
    fun retryReadingEnglish() {
        val selected = _state.value
        val id = selected.active?.id ?: return
        if (selected.englishIssue == null) return
        runLocalWork(StudioLocalOperation.READ_ENGLISH) {
            val disk = protectEnglish(id) {
                store.englishSnapshot(id, selected.cues) ?: throw StudioEnglishFileProblem(StudioEnglishIssue.MISSING)
            }
            _state.update { if (it.active?.id != id) it else it.copy(englishTrack = disk.track,
                englishStale = !disk.track.matches(it.cues), englishFileRevision = disk.revision, englishIssue = null,
                englishRecoveryRevision = null, englishLastOpened = null, error = null, info = "Saved English is available again.") }
        }
    }

    fun translateEnglish(contextLines: Int) {
        val selected = _state.value
        val project = selected.active ?: return
        if (selected.englishIssue != null) return
        val source = studioTranslatableCues(selected.cues)
        if (source.isEmpty()) return
        require(contextLines in setOf(0, 2, 4))
        val originalRevision = studioCueFingerprint(source)
        runWork("Checking and opening the offline English translator", background = true, translating = true, pausable = true) { check ->
            protectEnglish(project.id) { store.expectedEnglish(project.id, selected.englishFileRevision, selected.cues) }
            val translationDir = translationModelDir()
            check(savedTranslator.canCheckLocal(translationDir)) { "Check, restore or download the offline English translation model first." }
            val model = savedTranslator.modelName
            diagnostics.note("Offline text translation · " + model + " · " + source.size + " cues")
            val output = savedTranslator.translate(File(translationDir, model), source, contextLines, check) { done, total ->
                progress("Translating to English · Line $done/$total", if (total > 0) done.toFloat() / total else null)
            }
            check()
            check(output.size == source.size && output.indices.all { index ->
                output[index].startMs == source[index].startMs && output[index].endMs == source[index].endMs &&
                    output[index].sourceId == source[index].sourceId
            }) { "English cue identity or timing did not match the Japanese track. No files were changed." }
            val track = StudioEnglishTrack(originalRevision, model, contextLines, output)
            progress("Saving English track", null)
            synchronized(store) {
                val current = _state.value
                check(current.active?.id == project.id && track.matches(current.cues) && track.matches(store.loadCues(project.id))) {
                    "The Japanese track changed. Translate it again to update English."
                }
                check()
                val saved = protectEnglish(project.id) {
                    store.replaceEnglish(project.id, selected.englishFileRevision, current.cues, track)
                }
                _state.update { it.copy(englishTrack = saved.track, englishStale = false,
                    englishFileRevision = saved.revision, englishIssue = null, englishRecoveryRevision = null, englishLastOpened = null,
                    info = "English track saved in the project.") }
            }
        }
    }

    fun exportEnglish(uri: Uri, expectedProject: String? = _state.value.active?.id,
        expectedRevision: String? = _state.value.englishFileRevision, origin: StudioEnglishExport = StudioEnglishExport.SAVED) {
        val selected = _state.value
        val id = selected.active?.id
        val presented = when (origin) {
            StudioEnglishExport.SAVED -> selected.englishFileRevision
            StudioEnglishExport.READABLE_COPY -> selected.englishRecoveryRevision
            StudioEnglishExport.LAST_OPENED_COPY -> selected.englishLastOpened?.revision
        }
        if (id == null || id != expectedProject || expectedRevision == null || expectedRevision != presented ||
            (origin == StudioEnglishExport.SAVED) != (selected.englishIssue == null)) {
            _state.update { it.copy(error = "The English export selection changed. Choose the English file again.") }
            return
        }
        runLocalWork(StudioLocalOperation.SAVE_ENGLISH_SRT) { check ->
            val track = when (origin) {
                StudioEnglishExport.SAVED -> protectEnglish(id) {
                    store.expectedEnglish(id, expectedRevision, selected.cues)?.track
                        ?: throw StudioEnglishFileProblem(StudioEnglishIssue.MISSING)
                }
                StudioEnglishExport.READABLE_COPY -> protectEnglish(id) {
                    store.recoverableEnglish(id, selected.cues)?.takeIf { it.revision == expectedRevision }?.track
                        ?: throw StudioEnglishFileProblem(StudioEnglishIssue.COPIES)
                }
                // The person explicitly chose the earlier verified snapshot, NOT current disk.
                StudioEnglishExport.LAST_OPENED_COPY -> requireNotNull(selected.englishLastOpened).track
            }
            check()
            ctx.contentResolver.openOutputStream(uri, "wt")?.use {
                it.write(Subtitle.projectSrt(track.cues).toByteArray(Charsets.UTF_8))
            } ?: error("Could not open the export destination.")
            val message = when (origin) {
                StudioEnglishExport.SAVED -> "English SRT saved."
                StudioEnglishExport.READABLE_COPY -> "Readable English copy exported. The project was not changed."
                StudioEnglishExport.LAST_OPENED_COPY -> "Last opened English copy exported. The project was not changed."
            }
            _state.update { it.copy(info = message) }
        }
    }

    private fun savedExtractedWav(p: StudioProject): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && p.mode.video)
            automaticAudio?.savedName(audioReceiptKey(p)) else null

    fun refreshExtractedWav() {
        val before = _state.value
        val project = before.active?.takeIf { it.mode.video } ?: return
        if (before.running) return
        viewModelScope.launch(Dispatchers.IO) {
            val name = savedExtractedWav(project)
            _state.update { if (it.active?.id == project.id && !it.running && it.savedExtractedWav == before.savedExtractedWav)
                it.copy(savedExtractedWav = name) else it }
        }
    }

    fun saveExtractedWav(projectId: String) {
        val p = _state.value.active?.takeIf { it.id == projectId && it.mode.video } ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runWork("Preparing extracted WAV", background = true, pausable = true) { check ->
            val (out, _) = prepareProjectAudio(p, check)
            val result = publishProjectAudio(p, out, check)
            _state.update { if (it.active?.id == p.id) it.copy(info = result) else it }
        }
    }

    fun deleteExtractedWav(projectId: String) {
        val project = _state.value.active?.takeIf { it.id == projectId && it.mode.video } ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runLocalWork(StudioLocalOperation.DELETE_SAVED_WAV) { check ->
            check()
            checkNotNull(automaticAudio).deleteSaved(audioReceiptKey(project))
            _state.update { if (it.active?.id == project.id)
                it.copy(savedExtractedWav = null, info = "Saved WAV deleted. Original media and cached audio were kept.")
                else it }
        }
    }

    fun export(uri: Uri, audio: Boolean) {
        val s = _state.value
        val p = s.active ?: return
        if (audio && p.mode.subtitleOnly) return
        runLocalWork(if (audio) StudioLocalOperation.SAVE_AUDIO else StudioLocalOperation.EXPORT_SUBTITLES) { check ->
            if (audio) check(validAudio(p)) { "The recovery copy is missing. Extract the audio again." }
            ctx.contentResolver.openOutputStream(uri, "wt")?.buffered()?.use { out ->
                if (audio) store.audioFile(p).inputStream().buffered().use { input ->
                    val b = ByteArray(128 * 1024)
                    while (true) { check(); val n = input.read(b); if (n < 0) break; out.write(b, 0, n) }
                } else out.write(Subtitle.projectSrt(s.cues, preserveRecognizerSpacing = p.mode.subtitleOnly).toByteArray(Charsets.UTF_8))
            } ?: error("Could not open the export destination.")
            _state.update { it.copy(info = if (audio) "Audio saved." else "SRT exported.") }
        }
    }
    fun backupSubtitleProject(expectedId: String, folder: Uri) {
        val current = _state.value
        val p = current.active?.takeIf { it.id == expectedId } ?: return
        if (current.englishIssue != null) return
        runLocalWork(StudioLocalOperation.BACK_UP_PROJECT) { check ->
            val record = protectEnglish(p.id) {
                store.portableSnapshot(p, current.cues) { disk ->
                    if (disk?.revision != current.englishFileRevision)
                        throw StudioEnglishFileProblem(if (disk == null) StudioEnglishIssue.MISSING else StudioEnglishIssue.CHANGED)
                }
            }
            val name = StudioProjectArchiveDocuments.save(ctx.contentResolver, folder, record, check)
            _state.update { it.copy(info = "Project backup verified: $name") }
        }
    }
    fun restoreSubtitleProject(source: Uri) {
        runLocalWork(StudioLocalOperation.RESTORE_PROJECT) { check ->
            val record = ctx.contentResolver.openInputStream(source)?.use { StudioProjectArchive.read(it,check) }
                ?: error("Could not open this project backup.")
            val p = store.restorePortable(record,check)
            showProject(p)
            _state.update { it.copy(info = "Restored as a new subtitle project. Tap Studio to edit. Existing projects were not changed.") }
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
        runLocalWork(StudioLocalOperation.EXPORT_SUBTITLES) {
            ctx.contentResolver.openOutputStream(uri, "wt")?.use {
                it.write(output.body.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open the export destination.")
            _state.update { it.copy(info = output.extension.uppercase(java.util.Locale.ROOT) + " exported.") }
        }
    }
    fun prepareClassicCleanup() {
        val project = _state.value.active ?: return
        runLocalWork(StudioLocalOperation.CLEAN_RAW_JAPANESE) { check ->
            val source = store.rawJapaneseSrt(project.id)
                ?: error("No raw Japanese output for this project. Transcribe again first.")
            val raw = source.inputStream().use { StudioSrtImport.parse(it, check) }
            val dictionary = ctx.assets.open("whisperjav-cleanup/ja-v08.json").bufferedReader().use {
                JSONArray(it.readText())
            }
            val rules = ctx.assets.open("whisperjav-cleanup/rules-v09.json").bufferedReader().use {
                JSONArray(it.readText())
            }
            val filter = ClassicHallucination(List(dictionary.length()) { dictionary.getString(it) },
                List(rules.length()) { i ->
                    val rule = rules.getJSONObject(i)
                    ClassicHallucinationRule(rule.getString("pattern"), rule.getString("category"),
                        rule.optDouble("confidence", 0.9), rule.optString("replacement", ""))
                })
            val output = StudioClassicCleanedExport.prepare(raw, filter::clean, check)
                ?: error("No cues remained after cleanup. Raw subtitles and edits were kept.")
            check()
            _state.update {
                if (it.active?.id == project.id) it.copy(preparedClassicCleanup = project.id to output) else it
            }
        }
    }

    fun takeClassicCleanup(projectId: String?): StudioEditorExport? {
        val pending = _state.value.preparedClassicCleanup ?: return null
        _state.update { it.copy(preparedClassicCleanup = null) }
        return pending.second.takeIf { pending.first == projectId }
    }

    fun exportRawJapanese(uri: Uri) {
        val project = _state.value.active ?: return
        runLocalWork(StudioLocalOperation.SAVE_RAW_JAPANESE) { check ->
            val source = store.rawJapaneseSrt(project.id) ?: error("No raw Japanese output for this project. Transcribe again first.")
            ctx.contentResolver.openOutputStream(uri, "wt")?.buffered()?.use { out ->
                source.inputStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) { check(); val n = input.read(buffer); if (n < 0) break; out.write(buffer, 0, n) }
                }
            } ?: error("Could not open the export destination.")
            _state.update { it.copy(info = "Raw Japanese SRT saved.") }
        }
    }
    fun audioPath(p: StudioProject): File = store.audioFile(p)
    fun clearAudio() = runLocalWork(StudioLocalOperation.CLEAR_CACHED_AUDIO) {
        store.clearAudio()
        _state.update { it.copy(hasAudio = false, info = "Cached audio cleared. Subtitle edits and exported files were kept.") }
    }
}
