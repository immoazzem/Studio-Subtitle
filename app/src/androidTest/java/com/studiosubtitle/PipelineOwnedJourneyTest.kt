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

    private val publicationDir get() = File(ctx.noBackupFilesDir, "studio-owned-publication-fixture-v1")
    private val publicationTarget get() = File(publicationDir, "synthetic-slot.bin")
    private val ownerMarker get() = File(ctx.noBackupFilesDir, "studio-model-owner-v1")
    private val oldPublicationBytes get() = ByteArray(24607) { 'O'.code.toByte() }
    private fun publicationGeneration(): String = requireNotNull(pref.getString("generation", null)).also {
        assertEquals(it, UUID.fromString(it).toString())
    }
    private fun publicationStage() = File(publicationDir, "candidate-${publicationGeneration()}.part")
    private fun publicationState(label: String, action: String? = null) {
        text(label)
        action?.let { text(it) }
        assertLegacyUntouched()
        val state = (ctx.applicationContext as StudioApplication).studio.state.value
        assertFalse("Synthetic slot treated as installed ASR", state.modelsReady)
        assertFalse("Synthetic slot advertised in backup catalog", StudioModelBackup(ctx, store).installed().isNotEmpty())
    }
    private fun publicationCold() {
        setup(); ensureFreshPid(); launcher()
    }

    @Test fun publicationOriginalVerifies() {
        setup(); seedSentinels()
        val privateDir = java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
            java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        val privateFile = java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
            java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"))
        java.nio.file.Files.createDirectory(publicationDir.toPath(), privateDir)
        assertFalse(publicationTarget.exists())
        java.nio.file.Files.createFile(publicationTarget.toPath(), privateFile)
        publicationTarget.outputStream().use { out -> out.write(oldPublicationBytes); out.fd.sync() }
        launcher()
        text("Local QA model selected")
        text("Committed: 0 / 24607 bytes")
        tap("Download selected models")
        publicationState("Verified QA model")
        text("Committed: 24607 / 24607 bytes")
        assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
        assertTrue(ownerMarker.isFile)
        writeAck(publicationGeneration())
    }

    @Test fun publicationMissingActionBaseline() {
        publicationCold()
        publicationState("Verified QA model")
        // Prior real worker must fail exactly here, after verifying the actual GET.
        text("Publish QA fixture")
    }

    // Accessibility observation, not controller state. Log *only* these known UI labels,
    // from one active window, before the test runner tears down its Activity/process.
    private fun publicationUiEvidence() {
        val root = ins.uiAutomation.rootInActiveWindow
        val labels = listOf("VERIFIED" to "Verified QA model", "PUBLISHING" to "Publishing QA fixture",
            "HELD" to "QA transfer held", "WAIT" to "QA candidate waiting before rename",
            "STAGED" to "QA candidate staged", "PUBLISHED" to "QA fixture published; owner held",
            "SETTLED" to "QA fixture settled", "PUBLISH" to "Publish QA fixture", "SETTLE" to "Settle QA fixture")
        val seen = labels.filter { find(root, it.second) != null }.joinToString(",") { it.first }
        android.util.Log.i("OwnedPubUI", "UI=" + seen.ifEmpty { "NONE" })
    }

    @Test fun publicationDiagnosticControlledRefusal() {
        publicationCold()
        publicationState("Verified QA model", "Publish QA fixture")
        // Inject an already-existing, unanchored ONE-byte candidate *after* the legitimate
        // cold Verified panel. An actual button click must hold, not overwrite/adopt it.
        java.nio.channels.FileChannel.open(publicationStage().toPath(),
            java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE,
            java.nio.file.LinkOption.NOFOLLOW_LINKS).use { channel ->
            assertEquals(1, channel.write(java.nio.ByteBuffer.wrap(byteArrayOf(42))))
            channel.force(true)
        }
        try {
            tap("Publish QA fixture")
            publicationState("QA transfer held")
            assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
            assertArrayEquals(byteArrayOf(42), publicationStage().readBytes())
            assertTrue(ownerMarker.isFile)
        } finally { publicationUiEvidence() }
    }

    @Test fun publicationWaitForRenameKill() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().putBoolean("holdBeforeRename", true).commit())
        launcher()
        publicationState("Verified QA model", "Publish QA fixture")
        assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
        try {
            tap("Publish QA fixture")
            publicationState("QA candidate waiting before rename")
            assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
            assertTrue(ownerMarker.isFile)
            assertTrue(publicationStage().isFile)
        } finally { publicationUiEvidence() }
        writeAck(publicationGeneration())
        awaitKill()
    }

    @Test fun publicationColdStaged() {
        setup(); ensureFreshPid()
        assertTrue(pref.edit().remove("holdBeforeRename").commit())
        launcher()
        publicationState("QA candidate staged", "Publish QA fixture")
        SystemClock.sleep(1200)
        publicationState("QA candidate staged", "Publish QA fixture")
        assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
        assertTrue(ownerMarker.isFile)
    }

    @Test fun publicationColdHeld() {
        publicationCold()
        publicationState("QA transfer held")
        assertFalse(visible("Publish QA fixture"))
        assertFalse(visible("Settle QA fixture"))
    }

    @Test fun publicationBadCandidateRefusesPublish() {
        publicationCold()
        publicationState("QA candidate staged", "Publish QA fixture")
        // Fault after a genuine actionable UI observation; must revalidate on the tap.
        java.io.RandomAccessFile(publicationStage(), "rw").use {
            assertEquals(24607L, it.length())
            assertEquals(91, it.read())
            it.seek(0); it.write(90); it.fd.sync()
        }
        tap("Publish QA fixture")
        publicationState("QA transfer held")
        assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
        assertTrue(ownerMarker.isFile)
        // Host checks exact fault bytes and inode before restoring the staged candidate.
    }

    @Test fun publicationResumeExplicitly() {
        publicationCold()
        publicationState("QA candidate staged", "Publish QA fixture")
        tap("Publish QA fixture")
        publicationState("QA fixture published; owner held", "Settle QA fixture")
        assertTrue(ownerMarker.isFile)
        assertFalse(publicationStage().exists())
    }

    @Test fun publicationColdPublished() {
        publicationCold()
        publicationState("QA fixture published; owner held", "Settle QA fixture")
        SystemClock.sleep(1200)
        publicationState("QA fixture published; owner held", "Settle QA fixture")
        assertTrue(ownerMarker.isFile)
        assertFalse(visible("Publish QA fixture"))
    }

    @Test fun publicationBadDestinationRefusesSettlement() {
        publicationCold()
        publicationState("QA fixture published; owner held", "Settle QA fixture")
        // An equal-sized wrong target on a different inode is not settled merely by existence.
        // The independently pinned bytes remain at the anchor; host will restore the hard link.
        assertTrue(publicationTarget.delete())
        java.nio.file.Files.createFile(publicationTarget.toPath(),
            java.nio.file.attribute.PosixFilePermissions.asFileAttribute(
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")))
        publicationTarget.outputStream().use { out -> out.write(oldPublicationBytes); out.fd.sync() }
        tap("Settle QA fixture")
        publicationState("QA transfer held")
        assertTrue(ownerMarker.isFile)
        assertArrayEquals(oldPublicationBytes, publicationTarget.readBytes())
    }

    @Test fun publicationSettleExplicitly() {
        publicationCold()
        publicationState("QA fixture published; owner held", "Settle QA fixture")
        tap("Settle QA fixture")
        publicationState("QA fixture settled")
        assertFalse(ownerMarker.exists())
        assertFalse(visible("Publish QA fixture") || visible("Settle QA fixture"))
    }

    @Test fun publicationColdSettled() {
        publicationCold()
        publicationState("QA fixture settled")
        SystemClock.sleep(1200)
        publicationState("QA fixture settled")
        assertFalse(ownerMarker.exists())
        assertFalse(visible("Publish QA fixture") || visible("Settle QA fixture"))
    }

}
