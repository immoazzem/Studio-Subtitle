package com.studiosubtitle

import android.app.DownloadManager
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.runBlocking
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Uses only the real launcher and Pipeline accessibility controls. The host owns the HTTP peer. */
@RunWith(AndroidJUnit4::class)
class PipelineOwnedJourneyTest {
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = ins.targetContext
    private val pref get() = ctx.getSharedPreferences("studio_owned_fixture_qa", 0)
    private val legacy get() = ctx.getSharedPreferences("studio_model_downloads_v1", 0)
    private val ack get() = File(ctx.filesDir, "pipeline-owned-ack")
    private val store get() = StudioStore(ctx)
    private val sentinelName = "qa-non-catalog-installed-sentinel.bin"
    private val sentinels get() = listOf(File(store.models, sentinelName), File(store.legacyModels, sentinelName))
    private val sentinelBytes = listOf("external-installed-sentinel-v1", "legacy-installed-sentinel-v1")
    private val prefix get() = InstrumentationRegistry.getArguments().getString("prefix")?.toLong() ?: 8193L
    private val expectedPrefix get() = "Committed: $prefix / 24607 bytes"

    private fun find(n: AccessibilityNodeInfo?, label: String, clickable: Boolean = false): AccessibilityNodeInfo? {
        if (n == null || n.packageName?.toString() != ctx.packageName) return null
        if (n.isVisibleToUser && (n.text?.toString() == label || n.contentDescription?.toString() == label)) {
            if (!clickable) return n
            var a: AccessibilityNodeInfo? = n
            while (a != null) {
                if (a.isEnabled && a.isClickable) return a
                a = a.parent
            }
        }
        for (i in 0 until n.childCount) find(n.getChild(i), label, clickable)?.let { return it }
        return null
    }

    private fun visible(label: String) = find(ins.uiAutomation.rootInActiveWindow, label) != null

    private fun waitFor(label: String, ms: Long = 12_000, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + ms
        do {
            if (condition()) return
            SystemClock.sleep(75)
        } while (SystemClock.elapsedRealtime() < end)
        throw AssertionError("PIPELINE_OWNED_UI: missing " + label)
    }

    private fun text(label: String) = waitFor(label) { visible(label) }
    private fun tap(label: String) = waitFor("actionable " + label) {
        find(ins.uiAutomation.rootInActiveWindow, label, true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    private fun setup() {
        assumeTrue("Disposable localhost-only owned fixture", InstrumentationRegistry.getArguments().getString("ownedPipeline") == "loopback")
        assertEquals("35", android.os.Build.VERSION.SDK_INT.toString())
        assertEquals("x86_64", android.os.Build.SUPPORTED_ABIS.first())
        assertTrue(pref.edit().putBoolean("selected", true).commit())
        assertTrue(ctx.getSharedPreferences("studio_notice_choice", 0).edit().putBoolean("asked", true).commit())
    }

    private fun launcher() {
        ctx.startActivity(requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        waitFor("Studio launcher") {
            ins.uiAutomation.rootInActiveWindow?.packageName?.toString() == ctx.packageName
        }
        tap("Pipeline")
        text("STUDIO SUBTITLE / SETTINGS")
    }

    private fun assertQuietLegacyJournal() {
        val ids = mutableListOf<Long>()
        val dm = ctx.getSystemService(DownloadManager::class.java)
        requireNotNull(dm.query(DownloadManager.Query())).use { c ->
            while (c.moveToNext()) ids.add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)))
        }
        assertTrue("Legacy DownloadManager unexpectedly acquired rows: $ids", ids.isEmpty())
        assertTrue("Legacy journal unexpectedly changed: ${legacy.all.keys}", legacy.all.isEmpty())
    }

    private fun assertLegacyUntouched() {
        assertQuietLegacyJournal()
        assertTrue("Legacy model/stage inventory altered",
            listOf(store.models, store.legacyModels).all { d -> d.list().orEmpty().toSet() == setOf(sentinelName) })
        sentinels.zip(sentinelBytes).forEach { (file, bytes) -> assertEquals(bytes, file.readText()) }
        assertFalse("Legacy Stop unexpectedly available",visible("Stop downloads"))
        assertFalse("Legacy overlay unexpectedly available",visible("MODEL DOWNLOAD"))
    }

    private fun ensureFreshPid() {
        val old = ack.readText().trim().split(" ")
        assertEquals(2,old.size)
        assertTrue("Fresh process required, not simply Activity recreation",old[0].toInt() != Process.myPid())
        File(ctx.filesDir, "pipeline-cold-pid").outputStream().use {
            it.write(Process.myPid().toString().toByteArray(Charsets.US_ASCII)); it.fd.sync()
        }
    }

    private fun writeAck(generation: String) {
        assertEquals(generation,UUID.fromString(generation).toString())
        val pid = Process.myPid().toString()
        ack.outputStream().use { it.write(("$pid $generation\n").toByteArray(Charsets.US_ASCII)); it.fd.sync() }
        android.util.Log.i("PipelineOwnedQA","REAL UI ACK pid=$pid generation=$generation")
    }

    private fun awaitKill() {
        SystemClock.sleep(100_000)
        fail("Expected external SIGKILL of acknowledged live PID")
    }

    private fun seedSentinels() {
        assertFalse(ack.exists())
        sentinels.zip(sentinelBytes).forEach { (file, bytes) ->
            file.parentFile!!.mkdirs(); assertFalse(file.exists()); file.writeText(bytes)
        }
    }

    private fun bufferedAt(n: Long) {
        val vm = (ctx.applicationContext as StudioApplication).studio
        val diagnostic = vm.javaClass.methods.single { it.name.startsWith("ownedBufferedForQa") &&
            it.parameterCount == 0 }
        waitFor("actual stream buffered $n bytes") { (diagnostic.invoke(vm) as Number).toLong() == n }
    }

    private fun coldPaused() {
        setup(); ensureFreshPid(); launcher()
        text("Paused QA model"); text(expectedPrefix); text("Local QA model selected")
        text("Resume download"); assertLegacyUntouched()
    }

    @Test fun missingFixtureUiBaseline() {
        setup(); launcher()
        // Red must fail at this assertion, before ever tapping a selected-model download.
        text("Local QA model selected")
        text("Committed: 0 / 24607 bytes")
    }

    @Test fun pauseAndWaitForExternalKill() {
        setup()
        seedSentinels()
        val admission = StudioModelAdmission(ctx, store.models)
        admission.legacy {
            admission.requireLegacyIdle()
            OwnedFixturePublication.seedPredecessor(ctx.noBackupFilesDir.toPath())
            if (InstrumentationRegistry.getArguments().getString("slotSeed")=="fresh")
                SlotAction.seedOriginal(ctx.noBackupFilesDir.toPath())
        }
        launcher(); text("Local QA model selected"); text("Committed: 0 / 24607 bytes")
        assertLegacyUntouched()
        tap("Download selected models")
        text("Receiving QA model")
        // Debug diagnostic only determines the timing; user-visible count must still be zero.
        bufferedAt(prefix)
        text("Committed: 0 / 24607 bytes")
        tap("Pause download"); text("Paused QA model"); text(expectedPrefix)
        assertLegacyUntouched()
        writeAck(requireNotNull(pref.getString("generation",null)))
        // Remain in the live PID until host confirms peer closure, database and literal SIGKILL.
        awaitKill()
    }

    @Test fun pauseSuffixAndWaitForExternalKill() {
        assertEquals(5137L,prefix)
        coldPaused()
        val generation = requireNotNull(pref.getString("generation",null))
        tap("Resume download"); text("Resuming QA model"); text(expectedPrefix)
        if (InstrumentationRegistry.getArguments().getString("repeatBaseline") == "old-only") {
            // Old-worker negative is taken *during* a host-confirmed withheld 206,
            // never inferred from its later 4s read timeout.
            val live = File(ctx.filesDir,"qa-old-suffix-live")
            val sampled = File(ctx.filesDir,"qa-old-suffix-observed")
            assertFalse(sampled.exists())
            waitFor("host observed live 8452-byte suffix") { live.isFile }
            val end = SystemClock.elapsedRealtime() + 400
            do {
                val root = ins.uiAutomation.rootInActiveWindow
                assertNotNull("Old suffix was not visibly live",find(root,"Resuming QA model"))
                assertNotNull("Old suffix lost the previous committed count",find(root,expectedPrefix))
                assertNull("Old suffix unexpectedly exposed actionable Pause",find(root,"Pause download",true))
                SystemClock.sleep(50)
            } while (SystemClock.elapsedRealtime()<end)
            sampled.outputStream().use {
                it.write(Process.myPid().toString().toByteArray(Charsets.US_ASCII)); it.fd.sync()
            }
            // Let the real old transfer timeout and roll back before exact red.
            text("Resume refused; checkpoint kept"); text("Paused QA model")
            text(expectedPrefix); text("Resume download")
            assertLegacyUntouched()
            fail("PIPELINE_OWNED_UI: missing Pause download during live resumed suffix (sampled while held)")
        }
        // Candidate must actually expose and use an actionable Pause while the peer holds the body.
        waitFor("Pause download during resumed suffix") {
            find(ins.uiAutomation.rootInActiveWindow,"Pause download",true) != null
        }
        bufferedAt(13589L); text(expectedPrefix)
        tap("Pause download"); text("Paused QA model"); text("Committed: 13589 / 24607 bytes")
        text("Resume download"); assertEquals(generation,pref.getString("generation",null))
        assertLegacyUntouched()
        writeAck(generation)
        awaitKill()
    }

    @Test fun uninterruptedOriginalVerifies() {
        setup(); seedSentinels(); launcher()
        text("Local QA model selected"); text("Committed: 0 / 24607 bytes")
        assertLegacyUntouched()
        // No Pause/Resume actions; one complete 200 must be durably verified.
        tap("Download selected models")
        text("Verified QA model"); text("Committed: 24607 / 24607 bytes")
        assertLegacyUntouched()
        assertFalse("Verified fixture must not expose Pause or Resume",visible("Pause download") || visible("Resume download"))
        writeAck(requireNotNull(pref.getString("generation",null)))
        // Successful instrumentation return, not a claimed SIGKILL.
    }

    @Test fun coldPausedNoAutoResume() {
        coldPaused()
        SystemClock.sleep(1500)
        text("Paused QA model"); text(expectedPrefix); assertLegacyUntouched()
    }

    @Test fun coldMissingGenerationHolds() {
        setup(); ensureFreshPid()
        val generation = requireNotNull(pref.getString("generation", null))
        assertTrue(pref.edit().remove("generation").commit())
        try {
            launcher(); text("QA transfer held")
            assertLegacyUntouched()
        } finally { assertTrue(pref.edit().putString("generation", generation).commit()) }
    }

    @Test fun coldWrongGenerationHolds() {
        setup(); ensureFreshPid()
        val generation = requireNotNull(pref.getString("generation", null))
        assertTrue(pref.edit().putString("generation", UUID.randomUUID().toString()).commit())
        try {
            launcher(); text("QA transfer held")
            assertLegacyUntouched()
        } finally { assertTrue(pref.edit().putString("generation", generation).commit()) }
    }

    @Test fun coldLowCapacityRefuses() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putLong("ceiling", 0L).commit())
        try {
            launcher(); text("Paused QA model"); text(expectedPrefix)
            tap("Resume download"); text("Resume refused; checkpoint kept"); text(expectedPrefix)
            assertLegacyUntouched()
        } finally { assertTrue(pref.edit().remove("ceiling").commit()) }
    }

    @Test fun staleRangeKeepsCheckpoint() { resumeRefuses() }

    @Test fun truncatedRangeKeepsCheckpoint() { resumeRefuses() }

    private fun resumeRefuses() {
        coldPaused()
        tap("Resume download"); text("Resume refused; checkpoint kept")
        text(expectedPrefix); text("Resume download"); assertLegacyUntouched()
    }

    @Test fun exactRangeVerifies() {
        coldPaused()
        tap("Resume download"); text("Verified QA model"); text("Committed: 24607 / 24607 bytes")
        assertLegacyUntouched()
    }

    @Test fun actualLegacyStageRefusesFreshClaim() {
        setup()
        val part = File(store.legacyModels, "qa-legacy-stage.part")
        assertTrue(part.parentFile!!.mkdirs() || part.parentFile!!.isDirectory)
        assertFalse(part.exists())
        part.writeText("unresolved-legacy-stage-retained")
        launcher(); text("Local QA model selected")
        tap("Download selected models"); text("QA transfer held")
        assertEquals("unresolved-legacy-stage-retained",part.readText())
        assertFalse(File(ctx.noBackupFilesDir,"studio-model-owner-v1").exists())
        assertQuietLegacyJournal()
    }

    private fun expectHeld(label: String, action: () -> Unit) {
        try {
            action()
            fail("$label did not reject a held owner")
        } catch (_: ExclusiveTransferSlot.Held) { }
    }

    @Test fun actualLegacyEntryPointsRejectHeldOwner() {
        coldPaused()
        val b = StudioModelBackup(ctx,store)
        val transfer = StudioModelTransfer(ctx,store.models)
        val stage = File(store.models,".studio-model-restore-qa-existing.partial")
        assertFalse(stage.exists())
        stage.writeText("unresolved-restore-stage-retained")
        try {
            assertTrue("Owned bytes must not appear in backup catalog", b.installed().isEmpty())
            expectHeld("backup restore") {
                b.restore(Uri.parse("file:///qa-does-not-exist"),{}, { _,_ -> fail("restore started") })
            }
            // Startup restore cleanup can refuse or no-op; either must leave existing bytes intact.
            try { b.cleanInterruptedRestore() } catch (_: ExclusiveTransferSlot.Held) {}
            assertEquals("unresolved-restore-stage-retained",stage.readText())
            expectHeld("legacy continue") {
                runBlocking { transfer.fetch(listOf(StudioModels.speech), continueOnly=true,
                    checkStop={}, report={ _,_ -> fail("legacy continue reported work") }) }
            }
            expectHeld("legacy Stop") {
                runBlocking { transfer.discardUnfinished(listOf(StudioModels.speech),{ fail("legacy Stop started") },{}) }
            }
            assertEquals("unresolved-restore-stage-retained",stage.readText())
        } finally { assertTrue(stage.delete()) }
        assertLegacyUntouched()
    }

    @Test fun coldVerifiedWithoutAutoDownload() {
        setup(); ensureFreshPid(); launcher()
        text("Verified QA model"); text("Committed: 24607 / 24607 bytes")
        SystemClock.sleep(1500)
        assertLegacyUntouched()
        assertFalse("Verified fixture must not become an actual model or a legacy Continue job",visible("MODEL DOWNLOAD"))
        val state = (ctx.applicationContext as StudioApplication).studio.state.value
        assertFalse("QA fixture treated as actual installed ASR",state.modelsReady)
        assertFalse("QA fixture left a legacy Continue job",state.downloading)
        assertFalse("QA fixture became a backup model",StudioModelBackup(ctx,store).installed().isNotEmpty())
    }

    private val generationDir get() = File(ctx.noBackupFilesDir, "studio-private-generations-v1")
    private val legacyFixture get() = File(ctx.noBackupFilesDir, "studio-private-legacy-v1")
    private val ownerMarker get() = File(ctx.noBackupFilesDir, "studio-model-owner-v1")
    private val legacyBody get() = File(legacyFixture, "legacy.bin")
    private fun publicationGeneration(): String = requireNotNull(pref.getString("generation", null)).also {
        assertEquals(it, UUID.fromString(it).toString())
    }

    private fun generationState(label: String, action: String? = null) {
        text(label)
        action?.let { text(it) }
        assertLegacyUntouched()
        val state = (ctx.applicationContext as StudioApplication).studio.state.value
        assertFalse("Synthetic generation treated as installed ASR", state.modelsReady)
        assertFalse("Synthetic generation advertised in backup catalog", StudioModelBackup(ctx, store).installed().isNotEmpty())
        assertArrayEquals(ByteArray(24607) { 'O'.code.toByte() }, legacyBody.readBytes())
    }

    @Test fun generationRefusesActiveLegacy() {
        // Separate fresh disposable scenario. The destination isn't a .part file;
        // only the real provider row and its live loopback body explain the refusal.
        setup()
        val dm = ctx.getSystemService(DownloadManager::class.java)
        val dest = File(store.models, "qa-live-legacy-source.bin")
        assertFalse(dest.exists())
        assertFalse(generationDir.exists() || legacyFixture.exists() || ownerMarker.exists())
        assertQuietLegacyJournal()
        val admission = StudioModelAdmission(ctx, store.models)
        var id = -1L
        admission.legacy {
            admission.requireLegacyIdle()
            id = dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37372/legacy"))
                .setDestinationUri(Uri.fromFile(dest))
                .setTitle("Independent synthetic legacy QA"))
        }
        assertTrue(id > 0)
        val release = File(ctx.filesDir, "generation-legacy-release")
        val observed = File(ctx.filesDir, "generation-legacy-ack")
        assertFalse(release.exists() || observed.exists())
        fun liveCount(): Long? = requireNotNull(dm.query(DownloadManager.Query().setFilterById(id))).use { c ->
            if (c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_RUNNING) {
                val n = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val total = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                if (n in 1L until 4194304L && total == 4194304L) n else null
            } else null
        }
        run {
            waitFor("actual Android Downloads live row", 45_000) { liveCount() != null }
            var seedEntered = false
            expectHeld("legacy admission while OS owns live row") {
                admission.legacy {
                    admission.requireLegacyIdle()
                    seedEntered = true
                    OwnedFixturePublication.seedPredecessor(ctx.noBackupFilesDir.toPath())
                }
            }
            assertFalse("Migration ran despite real pending transfer", seedEntered)
            assertFalse(generationDir.exists() || legacyFixture.exists() || ownerMarker.exists())
            val bytes = requireNotNull(liveCount())
            observed.outputStream().use { out ->
                out.write(("${Process.myPid()} $id $bytes\n").toByteArray(Charsets.US_ASCII));out.fd.sync()
            }
            waitFor("host independently confirms that peer is still withholding the legacy body", 45_000) {
                if (release.isFile) true else {
                    assertNotNull("provider no longer live before host readback", liveCount())
                    false
                }
            }
        }
        waitFor("separate legacy control completed naturally", 45_000) {
            requireNotNull(dm.query(DownloadManager.Query().setFilterById(id))).use { c ->
                c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL &&
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)) == 4194304L
            }
        }
        assertEquals(4194304L, dest.length())
        // Leave this separate control's completed provider row and file intact.
        // After independent host readback, the disposable scenario reset is the only teardown.
    }

    @Test fun generationPrePointerKill() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putBoolean("holdBeforeRename", true).commit())
        launcher()
        generationState("Verified QA model", "Publish QA fixture")
        tap("Publish QA fixture")
        try {
            generationState("QA candidate waiting before rename")
        } catch (e: AssertionError) {
            // Preserve the original failing assertion and inspect only known UI labels.
            val known = linkedMapOf(
                "QA transfer held" to "HELD", "Publishing QA fixture" to "PUBLISHING",
                "Verified QA model" to "VERIFIED", "QA candidate staged" to "STAGED",
                "QA candidate waiting before rename" to "WAITING",
                "QA fixture published; owner held" to "PUBLISHED", "QA fixture settled" to "SETTLED",
                "Publish QA fixture" to "PUBLISH_BUTTON", "Settle QA fixture" to "SETTLE_BUTTON")
            val present = known.filterKeys { visible(it) }.values.joinToString(",").ifEmpty { "NONE" }
            android.util.Log.i("QaPipelineStage", "PANEL_PRESENT $present")
            throw e
        }
        assertTrue(ownerMarker.isFile)
        writeAck(publicationGeneration())
        awaitKill()
    }

    @Test fun generationColdStaged() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().remove("holdBeforeRename").commit())
        launcher()
        generationState("QA candidate staged", "Publish QA fixture")
        SystemClock.sleep(1500)
        generationState("QA candidate staged", "Publish QA fixture")
        assertTrue(ownerMarker.isFile)
        assertFalse(visible("Settle QA fixture"))
    }

    @Test fun generationColdHeld() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA transfer held")
        assertFalse(visible("Publish QA fixture") || visible("Settle QA fixture"))
        assertTrue(ownerMarker.isFile)
    }

    @Test fun generationPostPointerKill() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().remove("holdBeforeRename").commit())
        launcher()
        generationState("QA candidate staged", "Publish QA fixture")
        tap("Publish QA fixture")
        // The actual controller emits this only after publish returns following the
        // pointer commit and directory sync. Settlement remains a distinct user action.
        generationState("QA fixture published; owner held", "Settle QA fixture")
        assertTrue(ownerMarker.isFile)
        writeAck(publicationGeneration())
        awaitKill()
    }

    @Test fun generationColdPublished() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA fixture published; owner held", "Settle QA fixture")
        SystemClock.sleep(1500)
        generationState("QA fixture published; owner held", "Settle QA fixture")
        assertTrue(ownerMarker.isFile)
        assertFalse(visible("Publish QA fixture"))
    }

    @Test fun generationSettleExplicitly() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA fixture published; owner held", "Settle QA fixture")
        tap("Settle QA fixture")
        generationState("QA fixture settled")
        assertFalse(ownerMarker.exists())
        assertFalse(visible("Publish QA fixture") || visible("Settle QA fixture"))
    }

    @Test fun generationColdSettled() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA fixture settled")
        SystemClock.sleep(1500)
        generationState("QA fixture settled")
        assertFalse(ownerMarker.exists())
        assertFalse(visible("Publish QA fixture") || visible("Settle QA fixture"))
    }
    // Host observes app-private proof while instrumentation and the live UI stay
    // in the SAME process. Releases are test-driver-only barriers, never a
    // substitute for the Pipeline read/publish/settle buttons.
    private fun readerBarrier(label: String, kill: Boolean = false) {
        val witness = File(ctx.filesDir, "qa-reader-barrier-$label")
        val release = File(ctx.filesDir, "qa-reader-release-$label")
        assertFalse(witness.exists() || release.exists())
        witness.outputStream().use { out ->
            out.write(("${Process.myPid()}\n").toByteArray(Charsets.US_ASCII)); out.fd.sync()
        }
        if (kill) awaitKill()
        waitFor("host readback at reader boundary $label", 120_000) { release.isFile }
    }

    private fun openQaReader(lane: String) {
        tap("Read QA $lane")
        text("Finish QA $lane")
    }

    private fun finishQaReader(lane: String) {
        tap("Finish QA $lane")
        text("QA $lane done")
    }

    private fun readerLiveSwitch(old: String, fresh: String, oldFirst: Boolean, staged: Boolean) {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putBoolean("holdBeforeRename", !staged).commit())
        launcher()
        generationState(if (staged) "QA candidate staged" else "Verified QA model", "Publish QA fixture")
        openQaReader(old)
        readerBarrier("old-held")
        // Only the user-visible Publish button switches the active pointer.
        tap("Publish QA fixture")
        if (!staged) {
            generationState("QA candidate waiting before rename")
            readerBarrier("candidate")
            assertTrue(pref.edit().remove("holdBeforeRename").commit())
        }
        generationState("QA fixture published; owner held", "Settle QA fixture")
        readerBarrier("committed")
        openQaReader(fresh)
        readerBarrier("both-held")
        // One orientation settles before either read completes. The other
        // leaves the owner held for a separate cold-reader process-death case.
        if (oldFirst) {
            tap("Settle QA fixture")
            generationState("QA fixture settled")
            readerBarrier("settled-both-held")
        }
        finishQaReader(if (oldFirst) old else fresh)
        readerBarrier("first-done")
        finishQaReader(if (oldFirst) fresh else old)
        readerBarrier("both-done")
        generationState(if (oldFirst) "QA fixture settled" else "QA fixture published; owner held")
    }

    @Test fun readerLiveSwitchOldA() = readerLiveSwitch("A", "B", true, true)
    @Test fun readerLiveSwitchOldB() = readerLiveSwitch("B", "A", false, false)

    @Test fun readerColdStaged() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().remove("holdBeforeRename").commit())
        launcher()
        generationState("QA candidate staged", "Publish QA fixture")
        openQaReader("A")
        readerBarrier("cold-staged-reader", true)
    }

    @Test fun readerColdCommitted() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().remove("holdBeforeRename").commit())
        launcher()
        generationState("QA fixture published; owner held", "Settle QA fixture")
        openQaReader("A")
        readerBarrier("cold-committed-reader", true)
    }

    @Test fun readerColdSettled() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA fixture settled")
        openQaReader("A")
        readerBarrier("cold-settled-held")
        finishQaReader("A")
        readerBarrier("cold-settled-done")
        generationState("QA fixture settled")
    }

    @Test fun readerColdHeld() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA transfer held")
        tap("Read QA A"); text("QA A refused")
        tap("Read QA B"); text("QA B refused")
        assertFalse(visible("Publish QA fixture") || visible("Settle QA fixture"))
        // Separate process invocations/fixtures use a private distinguishing tag
        // supplied by the independent host; UI and reader never consume it.
        val condition = requireNotNull(InstrumentationRegistry.getArguments().getString("readerCondition"))
        assertTrue(condition in setOf("unknown", "pointer"))
        readerBarrier("cold-held-$condition")
    }

    private val retireStatus get() = File(ctx.filesDir,"qa-retire-result")
    private val retireArm get() = File(ctx.filesDir,"qa-retire-arm")

    private fun retire(state: String, arm: Boolean = false) {
        assertTrue(!retireStatus.exists() || retireStatus.delete())
        if (retireArm.exists()) assertTrue(retireArm.delete())
        if (arm) retireArm.outputStream().use { out ->
            out.write((state+"\n").toByteArray(Charsets.US_ASCII));out.fd.sync()
        }
        tap("Retire QA predecessor")
        waitFor("explicit retirement outcome $state", 25_000) {
            retireStatus.isFile && retireStatus.readText() == "${Process.myPid()} $state\n"
        }
        assertLegacyUntouched()
    }

    @Test fun retireLiveReaders() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().remove("holdBeforeRename").commit())
        launcher()
        generationState("QA candidate staged", "Publish QA fixture")
        openQaReader("A")
        readerBarrier("retire-old-held")
        tap("Publish QA fixture")
        generationState("QA fixture published; owner held", "Settle QA fixture")
        tap("Settle QA fixture")
        generationState("QA fixture settled")
        retire("BUSY")
        readerBarrier("retire-busy-old")
        openQaReader("B")
        readerBarrier("retire-both-held")
        retire("BUSY")
        readerBarrier("retire-busy-both")
        finishQaReader("A")
        retire("BUSY")
        readerBarrier("retire-busy-new")
        finishQaReader("B")
        readerBarrier("retire-both-closed")
        generationState("QA fixture settled")
    }

    @Test fun retireInterruptedAtBoundary() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA fixture settled")
        val state = requireNotNull(InstrumentationRegistry.getArguments().getString("readerCondition"))
        assertTrue(state in setOf("INTENT", "UNLINKED", "RETIRED"))
        retire(state, true)
        readerBarrier("retire-kill-$state", true)
    }

    @Test fun retireColdNoAutomaticCleanup() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA fixture settled")
        val state = requireNotNull(InstrumentationRegistry.getArguments().getString("readerCondition"))
        assertTrue(state in setOf("INTENT", "UNLINKED", "RETIRED"))
        SystemClock.sleep(1500)
        readerBarrier("retire-cold-$state")
        openQaReader("A")
        readerBarrier("retire-cold-$state-held")
        finishQaReader("A")
        readerBarrier("retire-cold-$state-done")
        generationState("QA fixture settled")
    }

    @Test fun retireColdUnknownRefuses() {
        setup(); ensureFreshPid(); launcher()
        generationState("QA transfer held")
        retire("REFUSED")
        val tag = requireNotNull(InstrumentationRegistry.getArguments().getString("readerCondition"))
        assertTrue(tag in setOf("unknown", "receipt", "copy"))
        readerBarrier("retire-refused-$tag")
    }

    // Instrumentation SETUP only. Not a registration path, owner, model, or implicit
    // probe inside a publish/refusal. Both specimen directories stay in charged inventory.
    private fun makeRepeatQuoteSpecimens() {
        val empty=listOf("readers.lock","writer.lock")
        val small=listOf("base.creation","base.owner","active","operation","retire.ready","retire.issuance","pointer.next")
        val sizes=listOf(24607,57391,98333)
        for (n in 2..3) {
            val d=File(ctx.noBackupFilesDir,"studio-quote-sample-$n")
            assertTrue(d.mkdir()) // explicit fresh setup; never reuse/clean an older directory
            android.system.Os.chmod(d.path,448)
            val lengths=linkedMapOf(
                "g-aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa.bin" to sizes[n-2],
                "g-bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb.bin" to sizes[n-1])
            for (k in small) lengths[k]=512
            for (k in empty) lengths[k]=0
            for ((name,len) in lengths) {
                val f=File(d,name);assertTrue(f.createNewFile())
                f.outputStream().use { out ->
                    out.write(ByteArray(len) { i -> (i and 255).toByte() })
                    android.system.Os.chmod(f.path,if (name in empty) 384 else 256)
                    out.fd.sync()
                }
            }
        }
    }

    @Test fun repeatOriginalQualifiedRetirement() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putBoolean("holdBeforeRename",false).remove("qa_repeat_controls").commit())
        launcher()
        generationState("Verified QA model","Publish QA fixture")
        tap("Publish QA fixture")
        generationState("QA fixture published; owner held","Settle QA fixture")
        tap("Settle QA fixture")
        generationState("QA fixture settled")
        readerBarrier("repeat-foundation-settled")
        retire("RETIRED")
        makeRepeatQuoteSpecimens()
        readerBarrier("repeat-foundation-retired")
    }

    // Exactly one positive accessibility ACTION_CLICK; no retry or second publish on failure.
    // A failing case holds the same instrumentation process solely for outside readback.
    private fun witnessedRepeatPress(i: Int, label: String, next: String, out: File, state: String) {
        val witness=File(ctx.filesDir,"qa-repeat-ui-$i")
        var clicked="NOT_CLICKED"
        fun recordUi(outcome: String) {
            val root=ins.uiAutomation.rootInActiveWindow
            val flags=listOf(find(root,label)!=null,find(root,label,true)!=null,
                find(root,next)!=null,find(root,next,true)!=null).joinToString(" ")
            witness.outputStream().use {
                it.write(("${Process.myPid()} $i $outcome $clicked $flags\n").toByteArray(Charsets.US_ASCII))
                it.fd.sync()
            }
        }
        try {
            waitFor("actionable " + label) { find(ins.uiAutomation.rootInActiveWindow,label,true)!=null }
            val accepted=find(ins.uiAutomation.rootInActiveWindow,label,true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true
            clicked=if(accepted) "CLICK_ACCEPTED" else "CLICK_REJECTED"
            recordUi("DISPATCH")
            assertTrue("single positive accessibility click rejected",accepted)
            // Hold only a genuinely measured staged boundary for the ordinary-UID
            // observer. Keep the original 45s settlement assertion after that hold.
            val staged=File(ctx.filesDir,"qa-reader-barrier-repeat-staged-$i")
            val released=File(ctx.filesDir,"qa-reader-release-repeat-staged-$i")
            waitFor("explicit staged inventory $i",45_000) {
                staged.isFile && staged.readText().trim()==Process.myPid().toString()
            }
            waitFor("external allocation readback $i",120_000) { released.isFile }
            waitFor("explicit repeat step $i " + state,45_000) {
                out.isFile && out.readText().startsWith("${Process.myPid()} $i $state ")
            }
            recordUi("RECEIPT")
        } catch(e: AssertionError) {
            recordUi("FAILED")
            readerBarrier("repeat-failed-$i")
            throw e
        }
    }

    @Test fun repeatTwoRegisteredUpdates() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putBoolean("qa_repeat_controls",true).commit())
        launcher(); generationState("QA fixture settled")
        val labels=listOf("Check low budget 2","Publish fixture 2","Retire fixture 2","Close old reader 2","Retire fixture 2",
            "Check low budget 3","Publish fixture 3","Retire fixture 3","Close old reader 3","Retire fixture 3","Check round limit")
        val states=listOf("LOW","SETTLED","BUSY","CLOSED","RETIRED","LOW","SETTLED","BUSY","CLOSED","RETIRED","LIMIT")
        val out=File(ctx.filesDir,"qa-repeat-result")
        for ((i,label) in labels.withIndex()) {
            if(i==1 || i==6) {
                witnessedRepeatPress(i,label,labels[i+1],out,states[i])
            } else {
                tap(label)
                waitFor("explicit repeat step $i " + states[i],45_000) {
                    out.isFile && out.readText().startsWith("${Process.myPid()} $i ${states[i]} ")
                }
            }
            assertLegacyUntouched()
            readerBarrier("repeat-step-$i")
        }
        text("Repeat proof complete")
    }

    @Test fun repeatColdReadOnly() {
        setup(); ensureFreshPid(); launcher(); generationState("QA fixture settled")
        val g=UUID.fromString(publicationGeneration())
        OwnedFixturePublication.repeat(ctx.noBackupFilesDir.toPath(),g) { q ->
            assertEquals("RETIRED",q.inspect(2));assertEquals("RETIRED",q.inspect(3))
            assertEquals("23553e3b9ef61d6ab256b3bdaa417395fe09624b472fef51d8cffcc7ce278eca",q.verify(2))
            assertEquals("149e571485d20d117dfbede8fcdd9c53e099535fe44a488f1c498eb88ccca0ee",q.verify(3))
        }
        assertLegacyUntouched()
        readerBarrier("repeat-cold")
    }


    @Test fun slotTwoNewActives() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putBoolean("qa_slot_controls",true).commit())
        launcher(); generationState("QA fixture settled")
        val labels=listOf("Check slot budget","Enroll second in slot","Open slot reader","Publish third in slot","Retire prior in slot","Close slot reader","Retire prior in slot")
        val states=listOf("LOW","ENROLLED","OPEN","SETTLED","BUSY","CLOSED","RETIRED")
        val out=File(ctx.filesDir,"qa-slot-result")
        for ((i,label) in labels.withIndex()) {
            waitFor("enabled "+label) { find(ins.uiAutomation.rootInActiveWindow,label,true)!=null }
            assertTrue("one explicit slot click",find(ins.uiAutomation.rootInActiveWindow,label,true)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true)
            waitFor("explicit slot result "+i+" "+states[i],if(i==3) 180_000L else 45_000L) {
                out.isFile && out.readText().startsWith("${Process.myPid()} $i ${states[i]} ")
            }
            assertLegacyUntouched();readerBarrier("slot-step-$i")
        }
        text("Slot proof complete")
    }

    @Test fun slotColdReadOnly() {
        setup(); ensureFreshPid(); launcher(); generationState("QA fixture settled")
        SlotAction.with(ctx,UUID.fromString(publicationGeneration())) { s ->
            assertEquals(PrivateGenerations.State.RETIRED,s.inspect())
            s.open().use { h -> assertEquals("149e571485d20d117dfbede8fcdd9c53e099535fe44a488f1c498eb88ccca0ee",h.value().digest) }
        }
        assertLegacyUntouched();readerBarrier("slot-cold")
    }

    private fun mustHoldBank(reason: String, action: () -> Unit) {
        try { action() } catch (e: java.io.IOException) {
            if (reason.isNotEmpty()) assertTrue("Unexpected refusal: " + e.message, e.message?.contains(reason) == true)
            return
        }
        fail("Expected the unissued or busy bank to refuse")
    }
    // New rolling operations below invoke the *unwired* storage primitive within the
    // qualified original fixture boundary; none claim to be catalog download buttons.
    @Test fun epochBanksRotate() {
        setup(); ensureFreshPid(); launcher(); generationState("QA fixture settled")
        val g=UUID.fromString(publicationGeneration())
        val t=mutableListOf<String>()
        BankAndroid.with(ctx,g) { b -> t.add(b.fresh(BankAndroid.pin(0),BankAndroid.source(0)).key) }
        readerBarrier("epoch-bank-0")
        for (n in 1..6) {
            if(n==2) {
                BankAndroid.with(ctx,g) { b ->
                    b.open().use { reader ->
                        assertEquals(t[1],reader.ticket.key)
                        mustHoldBank("busy") { b.advance(t[1],BankAndroid.pin(n),BankAndroid.source(n)) }
                        assertArrayEquals(BankAndroid.body(1),reader.bytes.readBytes())
                    }
                    mustHoldBank("stale") { b.advance(t[0],BankAndroid.pin(n),BankAndroid.source(n)) }
                    mustHoldBank("incomplete source") { b.advance(t[1],BankAndroid.pin(n),BankAndroid.shortSource(n)) }
                    assertEquals(t[1],b.inspect().key)
                }
                readerBarrier("epoch-bank-refused")
            }
            if(n==4) {
                BankAndroid.with(ctx,g) { b ->
                    assertEquals(BankAndroid.pin(1).sha,BankAndroid.pin(3).sha)
                    mustHoldBank("stale") { b.advance(t[1],BankAndroid.pin(n),BankAndroid.source(n)) }
                    assertEquals(t[3],b.inspect().key)
                }
                readerBarrier("epoch-bank-aba")
            }
            BankAndroid.with(ctx,g) { b ->
                val active=b.advance(t[n-1],BankAndroid.pin(n),BankAndroid.source(n))
                assertEquals(n.toLong(),active.epoch);assertFalse(t.contains(active.key));t.add(active.key)
                b.open().use { r ->
                    assertEquals(active.key,r.ticket.key);assertArrayEquals(BankAndroid.body(n),r.bytes.readBytes())
                }
            }
            assertLegacyUntouched();readerBarrier("epoch-bank-$n")
        }
    }
    @Test fun epochBanksCold() {
        setup();ensureFreshPid();launcher();generationState("QA fixture settled")
        BankAndroid.with(ctx,UUID.fromString(publicationGeneration())) { b ->
            b.open().use { r -> assertEquals(6L,r.ticket.epoch);assertArrayEquals(BankAndroid.body(6),r.bytes.readBytes()) }
        }
        assertLegacyUntouched();readerBarrier("epoch-bank-cold")
    }
    @Test fun epochBanksInterrupted() {
        setup();ensureFreshPid();launcher();generationState("QA fixture settled")
        BankAndroid.withTerminal(ctx,UUID.fromString(publicationGeneration())) { b, tsource ->
            val t=b.inspect()
            assertEquals(6L,t.epoch)
            // This source is the original completed SQLite job, not the synthetic epoch-7 data.
            b.advanceTerminal(t.key,BankAndroid.terminalPin(),BankAndroid.terminal(tsource,
                { readerBarrier("epoch-bank-intent") }, { readerBarrier("epoch-bank-dirty",true) }))
            fail("Driver failed to kill the writer")
        }
    }
    @Test fun epochBanksColdHold() {
        setup();ensureFreshPid();assertTrue(pref.edit().putBoolean("qa_epoch_retry_control",true).commit());launcher();generationState("QA fixture settled")
        text("Retry interrupted fixture")
        assertFalse(visible("Interrupted fixture recovered") || visible("Retrying interrupted fixture"))
        BankAndroid.withTerminal(ctx,UUID.fromString(publicationGeneration())) { b, tsource ->
            mustHoldBank("") { b.inspect() }
            mustHoldBank("") { b.open().use { } }
            mustHoldBank("never adopt") { b.fresh(BankAndroid.pin(0),BankAndroid.source(0)) }
            val ticket=b.pending()
            assertTrue(ticket.matches(Regex("[a-f0-9]{64}")))
            // Test-only read of the previous page: even its exact ticket cannot make ordinary
            // Advance act as Retry. No ticket supplied by the outside observer.
            val active=RollingBanks.digest(File(ctx.noBackupFilesDir,"studio-epoch-banks/page0").readBytes())
            mustHoldBank("") { b.advanceTerminal(active,BankAndroid.terminalPin(),BankAndroid.terminal(tsource,null,null)) }
            mustHoldBank("") { b.advance(active,BankAndroid.pin(1),BankAndroid.source(1)) }
            mustHoldBank("") { b.retry("0".repeat(64),BankAndroid.terminalPin(),BankAndroid.terminal(tsource,null,null)) }
            mustHoldBank("") { b.retry(ticket,BankAndroid.pin(1),BankAndroid.terminal(tsource,null,null)) }
            assertEquals(ticket,b.pending())
        }
        assertLegacyUntouched();readerBarrier("epoch-bank-held")
    }
    @Test fun epochBanksExplicitRetry() {
        setup();ensureFreshPid();assertTrue(pref.edit().putBoolean("qa_epoch_retry_control",true).commit());launcher();generationState("QA fixture settled")
        val g=UUID.fromString(publicationGeneration())
        var exact:String?=null
        BankAndroid.withTerminal(ctx,g) { b, _ -> exact=b.pending() }
        text("Retry interrupted fixture")
        readerBarrier("epoch-bank-retry-ready")
        tap("Retry interrupted fixture")
        waitFor("explicit Retry UI outcome",60_000) { visible("Interrupted fixture recovered") || visible("Interrupted fixture retry held") }
        assertTrue("The actual Retry control must report success",visible("Interrupted fixture recovered"))
        BankAndroid.withTerminal(ctx,g) { b, tsource ->
            val retry=b.inspect()
            assertEquals(7L,retry.epoch)
            b.open().use { r ->
                assertEquals(retry.key,r.ticket.key)
                assertArrayEquals(tsource.bytes(),r.bytes.readBytes())
            }
            mustHoldBank("") { b.retry(requireNotNull(exact),BankAndroid.terminalPin(),BankAndroid.terminal(tsource,null,null)) }
        }
        assertLegacyUntouched();readerBarrier("epoch-bank-retried")
    }
    @Test fun epochBanksColdRecovered() {
        setup();ensureFreshPid();launcher();generationState("QA fixture settled")
        BankAndroid.withTerminal(ctx,UUID.fromString(publicationGeneration())) { b, tsource ->
            b.open().use { r ->
                assertEquals(7L,r.ticket.epoch)
                assertArrayEquals(tsource.bytes(),r.bytes.readBytes())
            }
        }
        assertLegacyUntouched();readerBarrier("epoch-bank-recovered-cold")
    }
}
