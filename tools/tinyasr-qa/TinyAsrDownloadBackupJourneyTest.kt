package com.studiosubtitle

import android.app.DownloadManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Selected tinyASR through normal ViewModel download, the genuine Android document tree,
 * negative restore controls, genuine verified backup recovery, and offline inference.
 * Host has supplied a generated original Japanese WAV only, never installed model files.
 * The disposable runner pins the two source URLs to an independent held HTTP peer.
 */
@RunWith(AndroidJUnit4::class)
class TinyAsrDownloadBackupJourneyTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val app get() = ins.targetContext.applicationContext as StudioApplication
    private val vm get() = app.studio
    private val store by lazy { StudioStore(app) }
    private val pins = StudioPreset.TinyAsrJapanese.required
    private val journal get() = app.getSharedPreferences("studio_model_downloads_v1", 0)
    private val dm get() = requireNotNull(app.getSystemService(DownloadManager::class.java))
    private val marks by lazy { File(app.cacheDir, "tinyasr-roundtrip").apply { check(mkdirs() || isDirectory) } }
    private val resolver get() = app.contentResolver

    private fun ui(action: () -> Unit) = ins.runOnMainSync { action() }
    private fun await(label: String, timeout: Long = 120_000L, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + timeout
        while (!condition()) {
            assertTrue("Timed out: $label | stage=${vm.state.value.stage} | info=${vm.state.value.info} | error=${vm.state.value.error}",
                SystemClock.elapsedRealtime() < end)
            SystemClock.sleep(50)
        }
    }

    /** Running=false may precede previous worker's final refresh; only a fresh job timestamp qualifies. */
    private fun begin(label: String, action: () -> Unit) {
        val before = vm.state.value.jobStartedMs
        var attempts = 0
        await("fresh normal user job $label", 30_000) {
            if (vm.state.value.jobStartedMs == before && !vm.state.value.running && !vm.state.value.downloading) {
                ui {
                    if (vm.state.value.jobStartedMs == before && !vm.state.value.running && !vm.state.value.downloading) {
                        attempts++
                        action()
                    }
                }
            }
            vm.state.value.jobStartedMs != before
        }
        println("TINYASR_ROUNDTRIP_JOB label=$label attempts=$attempts old=$before new=${vm.state.value.jobStartedMs}")
        await("settled $label", 300_000) { !vm.state.value.running && !vm.state.value.downloading }
    }

    private fun mark(name: String, value: String = "ok") {
        val file = AtomicFile(File(marks, name))
        val out = file.startWrite()
        try {
            out.write((value + "\n").toByteArray(Charsets.UTF_8))
            out.fd.sync()
            file.finishWrite(out)
        } catch (t: Throwable) {
            file.failWrite(out)
            throw t
        }
    }

    private fun rowCount() = requireNotNull(dm.query(DownloadManager.Query())).use { it.count }

    private data class Identity(val dev: Long, val ino: Long) {
        init { require(dev > 0 && ino > 0) }
    }

    private fun identity(file: File): Identity {
        val s = Os.lstat(file.path)
        check(OsConstants.S_ISREG(s.st_mode))
        return Identity(s.st_dev, s.st_ino)
    }

    /** Query the actual sole two issued rows, match the live preferences and raw
     * journal, and prove actual staging identity where the provider is writing.
     * Pending rows may lack a positive size/local URI. No filesystem seeding. */
    private fun heldRows(): JSONObject? {
        val tracked = journal.all
        if (tracked.size < pins.size) return null
        assertEquals(pins.map { it.name }.toSet(), tracked.keys)
        assertTrue(tracked.values.all { it is Long && it > 0 })
        val rows = JSONArray()
        var live = false
        val ids = mutableSetOf<Long>()
        requireNotNull(dm.query(DownloadManager.Query())).use { c ->
            if (c.count < pins.size) return null
            assertEquals(pins.size, c.count)
            while (c.moveToNext()) {
                fun long(name: String) = c.getLong(c.getColumnIndexOrThrow(name))
                fun string(name: String): String? = c.getString(c.getColumnIndexOrThrow(name))
                val id = long(DownloadManager.COLUMN_ID)
                val pin = pins.single { tracked[it.name] == id }
                assertTrue(ids.add(id))
                val journalId = journal.getLong(pin.name, -1)
                assertEquals(id, journalId)
                val status = long(DownloadManager.COLUMN_STATUS).toInt()
                val count = long(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)
                val total = long(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)
                val uri = requireNotNull(string(DownloadManager.COLUMN_URI))
                val description = requireNotNull(string(DownloadManager.COLUMN_DESCRIPTION))
                val local = string(DownloadManager.COLUMN_LOCAL_URI)
                val path = File(store.models, pin.name + ".part")
                val inode = if (path.exists()) identity(path) else null
                assertEquals(pin.url, uri)
                assertEquals("http://127.0.0.1:37371/models/" + pin.name, uri)
                assertEquals("Download continues if you leave the app", description)
                val expectedUri = Uri.fromFile(path).toString()
                if (status == DownloadManager.STATUS_PENDING) {
                    assertTrue(count == 0L && total in listOf(-1L, 0L, pin.bytes))
                    assertTrue(local.isNullOrEmpty() || local == expectedUri)
                } else {
                    assertEquals(DownloadManager.STATUS_RUNNING, status)
                    if (count <= 0L || total != pin.bytes || inode == null || local != expectedUri) return null
                    assertTrue(count in 1L until pin.bytes)
                    live = true
                }
                rows.put(JSONObject().put("id", id).put("name", pin.name)
                    .put("url", uri).put("uri", uri).put("status", status).put("bytes", count)
                    .put("total", total).put("local", local ?: JSONObject.NULL)
                    .put("description", description).put("journalId", journalId)
                    .put("stageDev", inode?.dev ?: 0L).put("stageIno", inode?.ino ?: 0L))
            }
        }
        if (!live || journal.all != tracked) return null
        val xml = File(app.dataDir, "shared_prefs/studio_model_downloads_v1.xml")
        if (!xml.isFile || File(xml.path + ".bak").exists()) return null
        val disk = mutableMapOf<String, Long>()
        xml.inputStream().use { input ->
            val parser = android.util.Xml.newPullParser().apply { setInput(input, "UTF-8") }
            while (parser.next() != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name != "map") {
                    assertEquals("long", parser.name)
                    val name = parser.getAttributeValue(null, "name")
                    assertNull(disk.put(name, parser.getAttributeValue(null, "value").toLong()))
                }
            }
        }
        if (disk != tracked) return null
        return JSONObject().put("rows", rows)
    }

    private fun verifyPin(pin: StudioModels.Model, input: () -> InputStream) {
        input().use { VerifiedModelCopy.verify(it, pin.bytes, pin.sha) }
        val rawBytes = if (pin == StudioTinyAsrModels.japanese)
            StudioTinyAsrModels.japaneseRawBytes else StudioTinyAsrModels.vadRawBytes
        val rawSha = if (pin == StudioTinyAsrModels.japanese)
            StudioTinyAsrModels.japaneseRawSha else StudioTinyAsrModels.vadRawSha
        input().use { archived ->
            GZIPInputStream(archived).use { VerifiedModelCopy.verify(it, rawBytes, rawSha) }
        }
    }

    private fun verifyInstalled(): Map<String, Identity> {
        assertEquals(pins.map { it.name }.toSet(), store.models.listFiles().orEmpty().map { it.name }.toSet())
        assertTrue(store.legacyModels.listFiles().orEmpty().isEmpty())
        assertEquals(0, rowCount())
        assertTrue(journal.all.isEmpty())
        return pins.associate { pin ->
            val f = File(store.models, pin.name)
            val before = identity(f)
            verifyPin(pin) { f.inputStream() }
            assertEquals(before, identity(f))
            pin.name to before
        }
    }

    /** Only the actual system picker may issue the URI grant. */
    private fun documentTree(activity: ActivityScenario<QaTinyAsrSafActivity>): Uri {
        activity.onActivity { it.openTree() }
        var choseFolder = false
        var confirmed = false
        val end = SystemClock.elapsedRealtime() + 80_000L
        while (QaTinyAsrSafActivity.granted == null) {
            assertNull(QaTinyAsrSafActivity.failure)
            assertTrue("Real system document picker did not grant designated folder", SystemClock.elapsedRealtime() < end)
            val root = ins.uiAutomation.rootInActiveWindow
            if (root != null && root.packageName?.toString() in
                setOf("com.google.android.documentsui", "com.android.documentsui")) {
                if (!choseFolder) {
                    val targetVisible = findNode(root, "StudioTinyASRQA") != null
                    if (targetVisible) {
                        val use = findNode(root, "Use this folder")
                        if (use != null && use.isEnabled && clickable(use)) choseFolder = true
                    }
                    if (!choseFolder && targetVisible) {
                        findNode(root, "StudioTinyASRQA")?.let { clickable(it) }
                    }
                } else if (!confirmed) {
                    findNode(root, "Allow")?.takeIf { it.isEnabled }?.let { confirmed = clickable(it) }
                }
            }
            SystemClock.sleep(180)
        }
        assertTrue("The actual folder-selection button was not exercised", choseFolder)
        val tree = requireNotNull(QaTinyAsrSafActivity.granted)
        assertEquals("com.android.externalstorage.documents", tree.authority)
        assertEquals(QaTinyAsrSafActivity.folderId, DocumentsContract.getTreeDocumentId(tree))
        assertTrue(resolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission && it.isWritePermission })
        println("TINYASR_SAF_TREE_GRANTED id=${DocumentsContract.getTreeDocumentId(tree)} read=true write=true confirmationClicked=$confirmed")
        return tree
    }

    private fun findNode(node: AccessibilityNodeInfo, label: String): AccessibilityNodeInfo? {
        if (node.text?.toString()?.trim()?.equals(label, ignoreCase = true) == true ||
            node.contentDescription?.toString()?.trim()?.equals(label, ignoreCase = true) == true) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            findNode(child, label)?.let { return it }
        }
        return null
    }

    private fun clickable(node: AccessibilityNodeInfo): Boolean {
        var n: AccessibilityNodeInfo? = node
        while (n != null) {
            if (n.isEnabled && n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            n = n.parent
        }
        return false
    }

    private fun children(tree: Uri): Map<String, Uri> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val fields = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        val result = linkedMapOf<String, Uri>()
        requireNotNull(resolver.query(children, fields, null, null, null)).use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val name = c.getString(1)
                assertNull(result.put(name, DocumentsContract.buildDocumentUriUsingTree(tree, id)))
            }
        }
        return result
    }

    private fun createBad(tree: Uri, name: String, payload: ByteArray): Uri {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val uri = requireNotNull(DocumentsContract.createDocument(resolver, parent, "application/octet-stream", name))
        val qualified = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getDocumentId(uri))
        requireNotNull(resolver.openOutputStream(qualified, "wt")).use { it.write(payload) }
        assertArrayEquals(payload, requireNotNull(resolver.openInputStream(qualified)).use { it.readBytes() })
        return qualified
    }

    private data class ProjectSnapshot(
        val project: StudioProject, val projectBytes: ByteArray, val audio: ByteArray,
        val cues: List<Cue>, val raw: ByteArray, val englishTrack: StudioEnglishTrack?,
    )

    private fun snapshot(project: StudioProject): ProjectSnapshot =
        ProjectSnapshot(project, File(app.filesDir, "studio/projects/${project.id}.json").readBytes(),
            store.audioFile(project).readBytes(), store.loadCues(project.id),
            requireNotNull(store.rawJapaneseSrt(project.id)).readBytes(), store.loadEnglish(project.id))

    private fun preserved(before: ProjectSnapshot) {
        val current = snapshot(before.project)
        assertEquals(before.project, store.projects().single { it.id == before.project.id })
        assertArrayEquals(before.projectBytes, current.projectBytes)
        assertArrayEquals(before.audio, current.audio)
        assertEquals(before.cues, current.cues)
        assertArrayEquals(before.raw, current.raw)
        assertEquals(before.englishTrack, current.englishTrack)
    }

    private fun originalJapanese(label: String): ProjectSnapshot {
        val fixture = File(app.filesDir, "tinyasr-roundtrip/canonical.wav")
        assertTrue(fixture.isFile)
        val project = StudioProject(UUID.randomUUID().toString(), "", label, 0, StudioMode.AUDIO,
            "tinyasr-qa-" + UUID.randomUUID(), System.currentTimeMillis())
        assertFalse(store.hasCues(project.id))
        val audio = store.audioFile(project)
        assertFalse(audio.exists())
        fixture.copyTo(audio)
        store.save(project)
        await("opened fresh project $label") {
            if (!vm.state.value.running && vm.state.value.active?.id != project.id) ui { vm.open(project) }
            val state = vm.state.value
            !state.running && state.active?.id == project.id && state.hasAudio && state.modelsReady
        }
        begin("Japanese:$label") { vm.start() }
        val state = vm.state.value
        assertNull("Actual Japanese inference failed", state.error)
        assertEquals(StudioPreset.TinyAsrJapanese, state.preset)
        assertTrue(state.savedCues && state.hasRawJapanese)
        assertTrue(state.jobTrace.any { it.label == "TinyASR Japanese ready" })
        assertTrue(state.jobTrace.any { it.label == "Saving subtitles" })
        val saved = snapshot(project)
        val text = saved.cues.joinToString("") { it.text.replace(Regex("\\s"), "") }
        assertTrue(saved.cues.isNotEmpty())
        val samples = StudioMedia.wavSampleCount(audio)
        assertTrue(saved.cues.all { it.text.isNotBlank() && it.startMs >= 0 && it.endMs > it.startMs && it.endMs <= (samples + 15) / 16 })
        assertTrue(saved.cues.zipWithNext().all { (a,b) -> a.startMs <= b.startMs })
        assertTrue("Original Japanese vocabulary missing: $text",
            listOf("今日","天気","明日","図書館","としょかん","てんき").count { it in text } >= 2)
        assertEquals(state.cues, saved.cues)
        assertTrue(saved.raw.toString(Charsets.UTF_8).contains("-->"))
        assertArrayEquals(fixture.readBytes(), saved.audio)
        println("TINYASR_ROUNDTRIP_JAPANESE label=$label project=${project.id} cues=${saved.cues.size} text=$text")
        return saved
    }

    @Test fun selectedDownloadAndVerifiedSafRoundtripOffline() {
        assertEquals(35, Build.VERSION.SDK_INT)
        assertTrue(Build.SUPPORTED_ABIS.contains("x86_64"))
        val fixture = File(app.filesDir, "tinyasr-roundtrip")
        assertEquals(setOf("canonical.wav"), fixture.listFiles().orEmpty().map { it.name }.toSet())
        assertTrue(store.models.listFiles().orEmpty().isEmpty())
        assertTrue(store.legacyModels.listFiles().orEmpty().isEmpty())
        assertTrue(journal.all.isEmpty())
        assertEquals(0, rowCount())
        ActivityScenario.launch(QaTinyAsrSafActivity::class.java).use { activity ->
            ui { vm.setSecondPreset(null); vm.setPreset(StudioPreset.TinyAsrJapanese) }
            await("TinyASR selected with missing models") {
                vm.state.value.preset == StudioPreset.TinyAsrJapanese && !vm.state.value.modelsReady
            }
            ui { vm.modelSetup() }
            var held: JSONObject? = null
            await("actual held DownloadManager rows with recorded positive ids") {
                assertTrue("Download watcher finished unexpectedly: ${vm.state.value.error}", vm.state.value.downloading)
                held = heldRows()
                held != null
            }
            mark("provider-held.json", requireNotNull(held).toString())
            await("genuine DownloadManager watcher completion", 300_000) {
                !vm.state.value.downloading && vm.state.value.modelsReady
            }
            val settledState = vm.state.value
            val before = verifyInstalled()
            val emitted = requireNotNull(held).getJSONArray("rows")
            for (i in 0 until emitted.length()) {
                val row = emitted.getJSONObject(i)
                val ino = row.getLong("stageIno")
                if (ino > 0 && row.getInt("status") == DownloadManager.STATUS_RUNNING)
                    assertEquals(Identity(row.getLong("stageDev"), ino), before[row.getString("name")])
            }
            val remaining = JSONArray()
            requireNotNull(dm.query(DownloadManager.Query())).use { c ->
                val idColumn = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                while (c.moveToNext()) remaining.put(c.getLong(idColumn))
            }
            val previous = JSONObject()
            for (i in 0 until emitted.length()) {
                val row = emitted.getJSONObject(i)
                previous.put(row.getString("name"), row.getLong("id"))
            }
            val finals = JSONObject()
            pins.forEach { pin ->
                val f = File(store.models, pin.name)
                val inode = before.getValue(pin.name)
                finals.put(pin.name, JSONObject().put("path", f.absolutePath)
                    .put("size", f.length()).put("dev", inode.dev).put("ino", inode.ino))
            }
            println("TINYASR_SELECTED_DOWNLOAD_VERIFIED ${before.entries.joinToString()}")
            mark("download-complete", JSONObject().put("previous", previous)
                .put("remaining", remaining).put("installed", finals).toString())
            // Do not open DocumentsUI until the host has separately read both final
            // files over adb and checked both compressed and inflated lengths/hashes.
            await("independent host readback and offline gate", 240_000) { File(marks, "offline-ready").isFile }
            assertNull(settledState.error)
            assertEquals("Models verified. Ready for offline transcription.", settledState.info)
            assertTrue(settledState.jobTrace.any { it.label == "Verifying TinyASR Japanese model" })
            assertTrue(settledState.jobTrace.any { it.label == "Verifying TinyASR Silero speech detector" })
            await("refreshed model asset list") { vm.modelAssets.value.map { it.key }.toSet() == pins.map { it.name }.toSet() }

            val tree = documentTree(activity)
            assertTrue(children(tree).isEmpty())
            val first = originalJapanese("before-restore")
            begin("save verified SAF") { vm.saveModelBackups(pins.map { it.name }, tree) }
            assertNull(vm.state.value.error)
            assertEquals("2 verified model backups saved.", vm.state.value.info)
            val backups = children(tree)
            assertEquals(pins.map { it.name }.toSet(), backups.keys)
            pins.forEach { pin ->
                val doc = backups.getValue(pin.name)
                verifyPin(pin) { requireNotNull(resolver.openInputStream(doc)) }
            }
            preserved(first)
            assertEquals(before, verifyInstalled())

            val goodVad = requireNotNull(resolver.openInputStream(backups.getValue(StudioTinyAsrModels.vad.name))).use { it.readBytes() }
            val corruptVad = goodVad.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 1).toByte() }
            val invalid = listOf(
                createBad(tree, "qa-invalid-size.gz", byteArrayOf(1,2,3)),
                createBad(tree, "qa-truncated.gz", goodVad.copyOf(8192)),
                createBad(tree, "qa-corrupt-same-size.gz", corruptVad),
            )
            try {
                for ((index, doc) in invalid.withIndex()) {
                    begin("negative SAF restore $index") { vm.restoreModelsFromBackup(listOf(doc)) }
                    assertEquals("No models were restored.", vm.state.value.info)
                    val failure = vm.state.value.error.orEmpty()
                    assertTrue(failure.startsWith("1 file(s) not restored."))
                    assertTrue(failure.contains(if (index == 2) "failed model verification" else "supported model size or name"))
                    assertEquals(before, verifyInstalled())
                    preserved(first)
                    println("TINYASR_SAF_NEGATIVE_RESTORE index=$index error=$failure")
                }
            } finally {
                invalid.forEach { assertTrue(DocumentsContract.deleteDocument(resolver, it)) }
            }
            assertEquals(backups, children(tree))
            // The only deleted app model files are the two freshly downloaded QA pins;
            // the verified SAF copies and all project data are kept.
            pins.forEach { pin -> assertTrue(File(store.models, pin.name).delete()) }
            assertTrue(store.models.listFiles().orEmpty().isEmpty())
            assertEquals(0, rowCount())
            preserved(first)
            begin("restore verified SAF") {
                vm.restoreModelsFromBackup(pins.map { backups.getValue(it.name) })
            }
            assertNull(vm.state.value.error)
            assertEquals("2 verified models restored.", vm.state.value.info)
            await("restored model readiness and backup assets") {
                vm.state.value.modelsReady && vm.modelAssets.value.map { it.key }.toSet() == backups.keys
            }
            val restored = verifyInstalled()
            preserved(first)
            assertEquals(backups, children(tree))
            pins.forEach { pin -> verifyPin(pin) { requireNotNull(resolver.openInputStream(backups.getValue(pin.name))) } }
            // Fresh project has no prior cues, so an idle/stale UI cannot pass this test.
            val second = originalJapanese("after-restore")
            preserved(first)
            preserved(second)
            assertEquals(restored, verifyInstalled())
            assertEquals(backups, children(tree))
            println("TINYASR_DOWNLOAD_SAF_ROUNDTRIP_PASS original=${first.project.id} restored=${second.project.id} modelCount=${restored.size} files=${backups.keys}")
            mark("roundtrip-complete")
        }
    }
}
