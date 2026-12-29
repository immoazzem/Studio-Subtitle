package com.studiosubtitle

import android.accessibilityservice.AccessibilityService
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.semantics.SemanticsActions
import org.junit.Rule
import org.junit.rules.TestRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.Closeable
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/** Real launcher activity, system Downloads rows and HTTP; only the two model payloads are synthetic. */
@RunWith(AndroidJUnit4::class)
class ModelDownloadControlJourneyTest {
    // Only the queued-click race needs the real Compose button's already-resolved action.
    private val delayedClickUi by lazy { createEmptyComposeRule() }
    @get:Rule val queuedClickRule = TestRule { base, test ->
        if (test.methodName == "queuedConfirmedStopWinsAsTimeoutTrackerRetires" ||
            (test.methodName == "coldPrepareForHostDeath" &&
                InstrumentationRegistry.getArguments().getString("coldCase") == "admitted"))
            delayedClickUi.apply(base,test) else base
    }
    private val ins get() = InstrumentationRegistry.getInstrumentation()
    private val ctx get() = ins.targetContext
    private val dm get() = ctx.getSystemService(DownloadManager::class.java)
    private val prefs get() = ctx.getSharedPreferences("studio_model_downloads_v1", Context.MODE_PRIVATE)
    private val models = listOf(StudioModels.speech, StudioModels.vad)
    private val dir get() = StudioStore(ctx).models
    private fun idle(label: String, max: Long = 20_000, condition: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + max
        do { if (condition()) return; SystemClock.sleep(90) } while (SystemClock.elapsedRealtime() < until)
        val top = ins.uiAutomation.rootInActiveWindow
        val found = mutableListOf<String>()
        fun snapshot(n: AccessibilityNodeInfo?) {
            if (n == null || found.size >= 45 || n.packageName?.toString() != ctx.packageName) return
            if (n.isVisibleToUser) listOfNotNull(n.text, n.contentDescription).forEach { found.add(it.toString().take(75)) }
            for (i in 0 until n.childCount) snapshot(n.getChild(i))
        }
        // This suite only runs on a clean emulator with synthetic data. Never inspect another app's UI.
        snapshot(top)
        throw AssertionError("Did not observe: " + label + "; package=" + top?.packageName + "; visible=" + found)
    }
    private fun node(root: AccessibilityNodeInfo?, s: String): AccessibilityNodeInfo? {
        if (root == null) return null
        if (root.isVisibleToUser && (root.text?.toString() == s || root.contentDescription?.toString() == s)) return root
        for (i in 0 until root.childCount) node(root.getChild(i), s)?.let { return it }
        return null
    }
    private fun text(s: String) = idle("visible " + s, 9_000) { node(ins.uiAutomation.rootInActiveWindow, s) != null }
    private fun tap(s: String) = idle("actionable " + s, 9_000) {
        var n = node(ins.uiAutomation.rootInActiveWindow, s)
        while (n != null) {
            if (n.isEnabled && n.isClickable && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return@idle true
            n = n.parent
        }
        false
    }
    // A null byte count means the row is absent, never just a hidden or zero-length progress bar.
    private fun row(id: Long): Long? = dm.query(DownloadManager.Query().setFilterById(id))?.use {
        if (it.moveToFirst()) it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)) else null
    }
    private fun id(i: Int) = prefs.getLong(models[i].name, -1)
    private fun live() = text("MODEL DOWNLOAD")
    private fun requireFixture() {
        assumeTrue("Only on the synthetic, localhost-only test configuration",
            InstrumentationRegistry.getArguments().getString("modelFixture") == "loopback")
        assertEquals(listOf("http://127.0.0.1:37371/speech","http://127.0.0.1:37371/vad"), models.map { it.url })
        assertTrue(models.all { it.bytes == 4_194_304L })
    }
    private fun launch(): ActivityScenario<MainActivity> {
        requireFixture()
        // Leave Android notification permission unchanged; the transfer must work without it.
        ctx.getSharedPreferences("studio_notice_choice", 0).edit().putBoolean("asked", true).commit()
        return ActivityScenario.launch(MainActivity::class.java)
    }
    private fun start() {
        tap("Pipeline")
        tap("Download selected models")
        live()
    }
    private fun stop() {
        tap("Stop downloads")
        text("Stop model downloads?")
        tap("Discard unfinished")
    }
    private fun noUnfinished() = models.none { prefs.contains(it.name) } &&
        dir.listFiles().orEmpty().none { it.name.endsWith(".part") }
    private fun payload(i: Int) = ByteArray(4_194_304) { if (i == 0) 83.toByte() else 86.toByte() }
    private fun log(s: String) { android.util.Log.i("StudioTransferQA", s) }

    @Test fun neutralAndroidProviderReadyBeforeProductJourneys() {
        requireFixture()
        Fixture().use { fixture ->
            // Infrastructure only, before the product is launched. One OS ID, no manual retry.
            // Permit Android's own network retry; never repair a failed model case by re-running it.
            fixture.limit("other",64)
            val target = File(requireNotNull(ctx.getExternalFilesDir(null)),"qa-provider-readiness.bin")
            val id = dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37371/other"))
                .setDestinationUri(Uri.fromFile(target)))
            try {
                var last = ""
                idle("single neutral OS readiness transfer successful/full",180_000) {
                    dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                        if (!c.moveToFirst()) return@use false
                        val status = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                        val reason = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                        val bytes = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                        val observed = "$status/$reason/$bytes"
                        if (last != observed) { last = observed; log("Neutral OS readiness: " + observed) }
                        check(status != DownloadManager.STATUS_FAILED) { "Neutral DownloadProvider readiness failed: " + observed }
                        status == DownloadManager.STATUS_SUCCESSFUL && bytes == 4_194_304L
                    } == true
                }
                assertArrayEquals(payload(1),target.readBytes())
                assertEquals(0,fixture.served("speech")); assertEquals(0,fixture.served("vad"))
                assertTrue(models.none { prefs.contains(it.name) })
                log("Neutral infrastructure gate: one OS ID completed/verified 4 MiB; no selected-model requests or journal; other GETs=" + fixture.served("other"))
            } finally { dm.remove(id) }
        }
    }


    /** Real Pipeline + confirmed Stop. The extra row is the test's separate neutral request;
     * an inspect may query this UID but must never adopt, pause, open or remove that row. */
    @Test fun rowStageVolumeThroughSelectedDownloadAndStop() {
        launch().use { Fixture().use { f ->
            val probe = AndroidRowSpaceProbe(ctx, dir)
            val otherDest = File(requireNotNull(ctx.getExternalFilesDir(null)), "qa-space-outside-selection.part")
            val other = dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37371/other"))
                .setDestinationUri(Uri.fromFile(otherDest)))
            try {
                idle("unrelated real row present and moving") { (row(other) ?: 0L) > 0L }
                f.holdHeaders("speech")
                f.limit("speech", 9); f.limit("vad", 64)
                log("SPACE before " + probe.volume() + " private=" + probe.volume(ctx.noBackupFilesDir))
                val watching = AtomicBoolean(true)
                val preparingSeen = AtomicReference<String?>(null)
                // Opportunistic read of the *real* pre/post-binder window. Never stall its writer.
                val watcher = thread(isDaemon = true) {
                    while (watching.get() && preparingSeen.get() == null) {
                        val p = prefs.all
                        models.firstOrNull { p[it.name] == -2L }?.let {
                            preparingSeen.set(runCatching { probe.sample(it, p).report("live-preparing") }
                                .getOrElse { e -> "SPACE live-preparing read failed: " + e.javaClass.simpleName })
                        }
                        SystemClock.sleep(2)
                    }
                }
                try { start() } finally { watching.set(false); watcher.join(3000) }
                check(!watcher.isAlive)
                log(preparingSeen.get() ?: "SPACE live PREPARING window not observed; controlled fixture is separate.")
                idle("speech headers actually withheld with both real positive IDs") {
                    id(0) > 0 && id(1) > 0 && f.served("speech") > 0
                }
                val first = id(0); val later = id(1)
                val early = probe.sample(models[0])
                log(early.report("before-speech-headers"))
                assertEquals(0, f.flushedThrough("speech"))
                assertEquals(first, early.row?.id)
                assertTrue(early.finding().startsWith("HOLD_"))
                if (early.row?.total != models[0].bytes)
                    assertFalse("an unknown total cannot be counted as ready", early.finding() == "TERMINAL_VIEWS_AGREE")
                f.releaseHeaders("speech")
                idle("peer flushed exact held prefix; Android reports partial speech and full VAD", 35_000) {
                    val s = coldRow(first); val v = coldRow(later)
                    f.flushedThrough("speech") == 589_824 &&
                        s != null && s.first == DownloadManager.STATUS_RUNNING && s.second in 1L until models[0].bytes &&
                        v == (DownloadManager.STATUS_SUCCESSFUL to 4_194_304L)
                }
                val beforePrefs = prefs.all; val beforeIds = probe.rows().map { it.id }.toSet()
                val a = probe.sample(models[0]); val b = probe.sample(models[1])
                val aa = probe.sample(models[0]); val bb = probe.sample(models[1])
                listOf(a to "running-a", b to "completed-a", aa to "running-b", bb to "completed-b")
                    .forEach { (v, label) -> log(v.report(label)) }
                log("SPACE peer speech flushedThrough=" + f.flushedThrough("speech") +
                    "; repeated row/path/provider observations stable: speech=" + (a.evidence() == aa.evidence()) +
                    " vad=" + (b.evidence() == bb.evidence()) + "; free space is not a byte attribution")
                for (sample in listOf(a, aa)) {
                    assertEquals(first, sample.row?.id); assertEquals(models[0].url, sample.row?.url)
                    assertEquals(first, sample.journal.id); assertEquals(DownloadManager.STATUS_RUNNING, sample.row?.status)
                    assertTrue(sample.finding().startsWith("HOLD_"))
                }
                for (sample in listOf(b, bb)) {
                    assertEquals(later, sample.row?.id); assertEquals(models[1].url, sample.row?.url)
                    assertEquals(later, sample.journal.id); assertEquals(4_194_304L, sample.row?.count)
                    if (sample.join != "UUID" || sample.row?.total != 4_194_304L)
                        assertTrue(sample.finding().startsWith("HOLD_"))
                    assertEquals(DownloadManager.STATUS_SUCCESSFUL, sample.row?.status)
                }
                assertTrue(other in aa.ownedIds && other != first && other != later)
                assertEquals(beforeIds, probe.rows().map { it.id }.toSet())
                val oldSpeech = requireNotNull(a.expected); val oldVad = requireNotNull(b.expected)
                assertFalse(File(dir, models[1].name).exists())
                assertEquals(beforePrefs, prefs.all)
                val gets = f.served("vad")
                stop(); awaitStopped(first, later)
                val after = probe.rows().map { it.id }.toSet()
                assertTrue(other in after && first !in after && later !in after)
                assertTrue(models.none { m -> listOf(m.name, "stage:"+m.name, "replace:"+m.name,
                    "request-source:"+m.name).any(prefs::contains) })
                assertFalse(oldSpeech.exists()); assertFalse(oldVad.exists())
                assertFalse(File(dir, models[0].name).exists())
                val installed = File(dir, models[1].name)
                assertArrayEquals(payload(1), installed.readBytes()); assertEquals(gets, f.served("vad"))
                log("SPACE after Stop removed selected IDs " + first + "/" + later + ", still owns neutral=" +
                    (other in after) + "; oldSpeech=" + probe.local(oldSpeech) + " oldVad=" + probe.local(oldVad) +
                    " publishedVAD=" + probe.local(installed) + " originalVadPath=" + b.path +
                    ", GETs speech/vad/other=" + listOf(f.served("speech"), f.served("vad"), f.served("other")) +
                    " " + probe.volume())
            } finally { dm.remove(other) }
        } }
    }

    /** A real same-URL row is NOT proof that a different prepared generation reached Android.
     * This private seeded journal is not presented as a captured interrupted production enqueue. */
    @Test fun preparedJournalRefusesAnUnrelatedSameSourceRow() {
        requireFixture()
        Fixture().use { f ->
            val m = models.first()
            val probe = AndroidRowSpaceProbe(ctx, dir)
            val token = java.util.UUID.randomUUID().toString()
            val another = java.util.UUID.randomUUID().toString()
            val d = File(dir, m.name + "." + another + ".part")
            val foreign = dm.enqueue(DownloadManager.Request(Uri.parse(m.url))
                .setDescription("Download continues if you leave the app. Ref: " + another)
                .setDestinationUri(Uri.fromFile(d)))
            try {
                idle("same-source wrong-generation provider row actually moving") { (row(foreign) ?: 0L) > 0L }
                check(prefs.edit().putLong(m.name, -2L).putString("stage:" + m.name, token)
                    .putString("request-source:" + m.name, m.url).commit())
                val journal = prefs.all
                val before = probe.rows().map { it.id }.toSet(); val gets = f.served("speech")
                repeat(2) {
                    val snap = probe.sample(m)
                    log(snap.report("seeded-unresolved-" + it) + " wrongGenerationRow=" + foreign)
                    assertTrue(foreign in snap.ownedIds); assertEquals(1, snap.sameSource)
                    assertEquals(0, snap.generationMatches); assertNull(snap.row)
                    assertEquals("HOLD_PREPARING_NO_EXACT_ROW", snap.finding())
                    assertFalse(requireNotNull(snap.expected).exists())
                }
                assertEquals(journal, prefs.all); assertEquals(before, probe.rows().map { it.id }.toSet())
                assertEquals(gets, f.served("speech")); assertEquals(0, f.served("vad"))
                assertNotNull(row(foreign))
            } finally {
                dm.remove(foreign)
                check(prefs.edit().remove(m.name).remove("stage:" + m.name).remove("request-source:" + m.name).commit())
            }
        }
    }

    // Original 513-byte owner fixture; never included in the application.
    private val exclusiveMarker get() = File(ctx.noBackupFilesDir,"studio-model-owner-v1")
    private val exclusiveAck get() = File(ctx.filesDir,"qa-exclusive-ack")
    private fun candidate(token: java.util.UUID) = File(ctx.noBackupFilesDir,"qa-exclusive-" + token + ".bin")
    private val ownedPin = "62b4a64a2838fe7ab7938515e8124c2a5d5ef8885929f8d10f1c04e251c04fd1"
    private fun pin(file:File) = java.security.MessageDigest.getInstance("SHA-256").digest(file.readBytes())
        .joinToString("") { "%02x".format(it) }
    private fun requireHeld(action:()->Unit): String {
        try { action() } catch (e:ExclusiveTransferSlot.Held) { return e.message.orEmpty() }
        throw AssertionError("admitted despite unresolved ownership")
    }
    private fun allIds() = requireNotNull(dm.query(DownloadManager.Query())).use { c ->
        buildSet<Long> { while(c.moveToNext()) add(c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))) }
    }
    private fun refusedPipeline(f: Fixture, tapFirst:Boolean = true) {
        val vm=(ctx.applicationContext as StudioApplication).studio
        if (tapFirst) { tap("Pipeline"); tap("Download selected models") }
        idle("real peer GET or final ownership refusal",30_000) {
            f.served("speech")+f.served("vad")>0 || (!vm.state.value.downloading && vm.state.value.error.orEmpty().contains("download slot"))
        }
        assertEquals("blocked Pipeline made an actual GET",0,f.served("speech")+f.served("vad"))
        assertTrue("confirmed normal refusal missing",vm.state.value.error.orEmpty().contains("download slot"))
        assertTrue(!vm.state.value.downloading && prefs.all.isEmpty() && allIds().isEmpty())
        text(requireNotNull(vm.state.value.error))
    }
    @Test fun unknownOwnerMarkerBlocksNormalPipeline() {
        launch().use { Fixture().use { f ->
            val unknown=byteArrayOf(88,0,79,87,78,63); exclusiveMarker.writeBytes(unknown)
            try {
                refusedPipeline(f)
                val owner=StudioModelAdmission(ctx,dir)
                requireHeld { owner.acquireOwned() }; requireHeld { owner.release(java.util.UUID.randomUUID()) { error("unexpected verifier") } }
                assertArrayEquals(unknown,exclusiveMarker.readBytes())
                log("EXCLUSIVE unknown: actual Pipeline refused; 0 GETs/rows; malformed marker byte-identical")
            } finally {
                // Only synthetic rows from the *ungated* red build need disposing before reinstall.
                models.indices.map(::id).filter { it>0 }.forEach { dm.remove(it) }
            }
        } }
    }

    @Test fun normalLegacyWinsAndStopKeepsVerifiedSibling() {
        launch().use { Fixture().use { f ->
            val (first,later)=completedBehindHeldSpeech(f)
            val journal=prefs.all.toMap(); val counts=listOf(f.served("speech"),f.served("vad"))
            val owner=StudioModelAdmission(ctx,dir)
            val reason=requireHeld { owner.acquireOwned() };assertTrue(reason.contains("existing legacy journal"))
            assertEquals(journal,prefs.all); assertEquals(setOf(first,later),allIds())
            assertFalse(exclusiveMarker.exists());assertEquals(0,f.served("owned"))
            stop();awaitStopped(first,later)
            assertArrayEquals(payload(1),File(dir,models[1].name).readBytes())
            assertFalse(File(dir,models[0].name).exists());assertEquals(counts,listOf(f.served("speech"),f.served("vad")))
            log("EXCLUSIVE legacy: refused owner on live IDs $first/$later ($reason); Stop kept verified 4194304-byte VAD; GETs $counts")
        } }
    }
    @Test fun unjournaledProviderRowAndUnresolvedInventoryCannotBeAdopted() {
        requireFixture(); val owner=StudioModelAdmission(ctx,dir)
        Fixture().use { f ->
            val file=File(requireNotNull(ctx.getExternalFilesDir(null)),"qa-exclusive-neutral.bin")
            val other=dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37371/other")).setDestinationUri(Uri.fromFile(file)))
            try {
                idle("unjournaled neutral row running") { (row(other)?:0L)>0L }
                assertTrue(prefs.all.isEmpty()); assertTrue(requireHeld { owner.acquireOwned() }.contains("Android still lists a transfer"))
                assertTrue(other in allIds());assertFalse(exclusiveMarker.exists())
                f.limit("other",64)
                idle("same neutral row successful") { coldRow(other)==(DownloadManager.STATUS_SUCCESSFUL to 4194304L) }
                assertTrue(requireHeld { owner.acquireOwned() }.contains("Android still lists a transfer"));assertArrayEquals(payload(1),file.readBytes())
            } finally { dm.remove(other) }
            idle("test neutral row settled") { allIds().isEmpty() }
            val model=models[0]
            assertTrue(prefs.edit().putLong(model.name,-2).putString("stage:"+model.name,java.util.UUID.randomUUID().toString())
                .putString("request-source:"+model.name,model.url).commit())
            val before=prefs.all.toMap(); assertTrue(requireHeld { owner.acquireOwned() }.contains("existing legacy journal"));assertEquals(before,prefs.all)
            assertTrue(prefs.edit().clear().commit())
            for (heldFile in listOf(File(dir,"qa-orphan.part"),File(dir,".studio-model-restore-qa.partial"),File(ctx.noBackupFilesDir,"studio-parked-download-v1.json.new"))) {
                heldFile.writeText("qa preserved"); requireHeld { owner.acquireOwned() }
                assertEquals("qa preserved",heldFile.readText());assertTrue(heldFile.delete())
            }
            val xml=File(ctx.dataDir,"shared_prefs/studio_model_downloads_v1.xml"); val original=xml.readBytes()
            for (s in listOf("<map>", "<map><long name='unknown' value='77'/></map>", "<map>garbage</map>")) {
                xml.writeText(s); requireHeld { owner.acquireOwned() };assertEquals(s,xml.readText())
            }
            xml.writeBytes(original)
            assertFalse(exclusiveMarker.exists());assertTrue(prefs.all.isEmpty() && allIds().isEmpty())
            assertEquals(1,f.served("other"));assertEquals(0,f.served("speech")+f.served("vad")+f.served("owned"))
            val clean=owner.acquireOwned()
            owner.release(clean) { check(!candidate(clean).exists() && f.served("owned")==0) } // empty/never-started fixture
            assertFalse(exclusiveMarker.exists())
            log("EXCLUSIVE unresolved: running+terminal neutral $other, PREPARING, orphan, parked temp and 3 bad disk journals refused; clean disk inventory then admitted; 0 model GETs")
        }
    }
    @Test fun claimHoldsPipelineAcrossObservedIdleToDurableMarker() {
        launch().use { Fixture().use { f ->
            val owner=StudioModelAdmission(ctx,dir)
            val inspected=java.util.concurrent.CountDownLatch(1); val finish=java.util.concurrent.CountDownLatch(1)
            val winner=java.util.concurrent.FutureTask<java.util.UUID> {
                // Production inventory and lock, with a deterministic pause after the empty snapshot.
                owner.slot.claim { owner.requireLegacyIdle();inspected.countDown()
                    check(finish.await(25,java.util.concurrent.TimeUnit.SECONDS)) }
            }
            thread(isDaemon=true) { winner.run() }
            try {
                check(inspected.await(5,java.util.concurrent.TimeUnit.SECONDS))
                tap("Pipeline");tap("Download selected models")
                idle("ordinary worker waiting for the shared lock") {
                    Thread.getAllStackTraces().any { (t,stack) -> t.state==Thread.State.BLOCKED &&
                        stack.any { it.className=="com.studiosubtitle.ExclusiveTransferSlot" && it.methodName=="legacy" } }
                }
                assertTrue(prefs.all.isEmpty() && allIds().isEmpty());assertEquals(0,f.served("speech")+f.served("vad"))
            } finally { finish.countDown() }
            val generation=winner.get(5,java.util.concurrent.TimeUnit.SECONDS)
            refusedPipeline(f,false); assertTrue(exclusiveMarker.readText().contains(generation.toString()))
            log("EXCLUSIVE race: actual Pipeline blocked after owned empty snapshot; owner then committed; 0 GETs")
        } }
    }
    @Test fun claimOneOfTwoOwnersThenWaitForKill() {
        requireFixture(); Fixture().use { f ->
            val start=java.util.concurrent.CountDownLatch(1);val ready=java.util.concurrent.CountDownLatch(2)
            val attempts=List(2) {
                java.util.concurrent.FutureTask<java.util.UUID?> {
                    ready.countDown();check(start.await(5,java.util.concurrent.TimeUnit.SECONDS))
                    try { StudioModelAdmission(ctx,dir).acquireOwned() } catch (_:ExclusiveTransferSlot.Held) { null }
                }.also { task->thread(isDaemon=true) { task.run() } }
            }
            check(ready.await(5,java.util.concurrent.TimeUnit.SECONDS));start.countDown()
            val g=attempts.mapNotNull { it.get(8,java.util.concurrent.TimeUnit.SECONDS) }.single()
            val http=java.net.URL("http://127.0.0.1:37371/owned").openConnection() as java.net.HttpURLConnection
            http.useCaches=false;http.instanceFollowRedirects=false;http.readTimeout=4000
            try {
                check(http.responseCode==200 && http.contentLength==513)
                http.inputStream.use { input->candidate(g).outputStream().use { out->input.copyTo(out);out.fd.sync() } }
            } finally {http.disconnect()}
            check(pin(candidate(g))==ownedPin && f.served("owned")==1 && allIds().isEmpty())
            val pid=android.os.Process.myPid(); check(exclusiveMarker.readText().contains(g.toString()))
            exclusiveAck.outputStream().use { out->out.write(("$pid $g").toByteArray());out.fd.sync() }
            log("EXCLUSIVE owner: two owners, one marker / one 513-byte GET; writer closed, candidate pinned; host kill PID $pid")
            SystemClock.sleep(85_000);fail("host did not kill the acknowledged process")
        }
    }
    @Test fun coldPipelineRequiresExactVerifiedOwnerRelease() {
        launch().use { Fixture().use { f ->
            val (oldPid,stored)=exclusiveAck.readText().split(" ");val g=java.util.UUID.fromString(stored)
            check(android.os.Process.myPid()!=oldPid.toInt()); val saved=exclusiveMarker.readBytes()
            refusedPipeline(f);val owner=StudioModelAdmission(ctx,dir)
            requireHeld { owner.release(java.util.UUID.randomUUID()) { error("stale release reached verifier") } }
            try {
                owner.release(g) { if(pin(candidate(g))!="expected-wrong-pin") throw java.io.IOException("wrong completion pin") }
                fail("wrong terminal pin released slot")
            } catch(e:java.io.IOException) { assertEquals("wrong completion pin",e.message) }
            assertArrayEquals(saved,exclusiveMarker.readBytes()); assertEquals(0,f.served("owned"))
            // This process is fresh, not the old writer. Require that generation's exact terminal candidate pin.
            owner.release(g) { check(candidate(g).length()==513L && pin(candidate(g))==ownedPin) }
            assertFalse(exclusiveMarker.exists())
            tap("Studio");tap("Pipeline");f.limit("speech",64);f.limit("vad",64);tap("Download selected models")
            val vm=(ctx.applicationContext as StudioApplication).studio
            idle("real verified files after deliberate release",45_000) {
                !vm.state.value.downloading && noUnfinished() && models.all { File(dir,it.name).isFile }
            }
            models.forEachIndexed { i,m->assertArrayEquals(payload(i),File(dir,m.name).readBytes()) }
            assertEquals(1,f.served("speech"));assertEquals(1,f.served("vad"));assertEquals(0,f.served("owned"))
            assertEquals(ownedPin,pin(candidate(g)))
            log("EXCLUSIVE cold: PID $oldPid -> "+android.os.Process.myPid()+
                "; stale token and wrong pin retained owner; legacy GETs 0 before/1 each after release; both 4194304-byte files verified")
        } }
    }

    @Test fun capacityRefusalAndExplicitRetry() {
        launch().use { Fixture().use { f ->
            val free=File(dir,"qa-capacity")
            free.writeText((39L shl 20).toString())
            tap("Pipeline"); tap("Download selected models")
            val vm=(ctx.applicationContext as StudioApplication).studio
            idle("actionable shortage") { !vm.state.value.downloading && vm.state.value.error.orEmpty().contains("Free at least 1 MiB") }
            text(requireNotNull(vm.state.value.error))
            assertTrue(noUnfinished()); assertEquals(0,f.served("speech")+f.served("vad"))
            free.writeText((40L shl 20).toString())
            tap("Studio"); tap("Pipeline"); tap("Download selected models")
            idle("retry reached both Android rows") { id(0)>=0 && id(1)>=0 }
            f.limit("speech",64); f.limit("vad",64)
            idle("both verified outputs",32000) { models.all { File(dir,it.name).isFile } && noUnfinished() }
            models.forEachIndexed { i,m -> assertArrayEquals(payload(i),File(dir,m.name).readBytes()) }
        } }
    }
    @Test fun siblingCapacityIsReserved() {
        launch().use { Fixture().use { f ->
            val partial=File(dir,models[0].name+".part")
            val old=dm.enqueue(DownloadManager.Request(Uri.parse(models[0].url)).setDestinationUri(Uri.fromFile(partial)))
            try {
                assertTrue(prefs.edit().putLong(models[0].name,old).commit())
                idle("held legacy row") { (row(old) ?: 0)>0 }
                File(dir,"qa-capacity").writeText((37L shl 20).toString())
                tap("Pipeline");tap("Download selected models")
                val vm=(ctx.applicationContext as StudioApplication).studio
                idle("observer active") { vm.state.value.downloading && vm.state.value.stage.contains("Downloading") }
                f.limit("speech",64)
                idle("original row installed; new row refused",32000) {
                    !vm.state.value.downloading && vm.state.value.error.orEmpty().contains("Free at least")
                }
                assertArrayEquals(payload(0),File(dir,models[0].name).readBytes())
                assertEquals(0,f.served("vad"));assertFalse(File(dir,models[1].name).exists())
            } finally { dm.remove(old) }
        } }
    }
    @Test fun backgroundProgressDeclineThenStop() {
        launch().use { _ -> Fixture().use { f ->
            val otherDest = File(requireNotNull(ctx.getExternalFilesDir(null)), "qa-independent.part")
            val other = dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37371/other"))
                .setDestinationUri(Uri.fromFile(otherDest)))
            try {
                start()
                idle("both OS IDs, with transferred bytes") { id(0) >= 0 && id(1) >= 0 && (row(id(0)) ?: 0L) > 0 }
                val first = id(0); val second = id(1)
                tap("Studio"); live()
                assertTrue(ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
                idle("the launcher, not this activity") {
                    val p = ins.uiAutomation.rootInActiveWindow?.packageName?.toString()
                    p != null && p != ctx.packageName
                }
                val before = requireNotNull(row(first))
                f.limit("speech", 40)
                idle("the same OS transfer making progress while the launcher is in front") {
                    (row(first) ?: -1L) >= before + 131_072 && ins.uiAutomation.rootInActiveWindow?.packageName?.toString() != ctx.packageName
                }
                val after = requireNotNull(row(first))
                ctx.startActivity(requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                live(); tap("Pipeline"); live()
                log("Foreground -> Home -> app: same transfer; bytes " + before + " -> " + after)
                tap("Job details")
                // Confirm the newly opened details window rather than targeting a stale strip during the transition.
                text("Back to workspace"); text("Continues in background")
                tap("Stop downloads"); text("Stop model downloads?"); tap("Keep downloading")
                assertNotNull(row(first)); assertNotNull(row(second))
                stop()
                idle("both selected OS jobs and their partial files removed") { row(first) == null && row(second) == null && noUnfinished() }
                assertNotNull("A transfer outside Studio's active set must survive", row(other))
                assertTrue(models.none { File(dir, it.name).exists() })
                log("Decline preserved both IDs; confirmed Stop cleared both selected rows and staging, retained unrelated OS transfer.")
            } finally { dm.remove(other) }
        } }
    }
    @Test fun actualVerifiedModelSurvivesStopAndRetry() {
        launch().use { _ -> Fixture().use { f ->
            f.limit("speech",64)
            start()
            val firstFile = File(dir, models[0].name)
            idle("first model verified/published while second is pending", 32_000) {
                firstFile.isFile && !prefs.contains(models[0].name) && id(1) >= 0 && (row(id(1)) ?: -1L) > 0
            }
            assertArrayEquals(payload(0), firstFile.readBytes())
            val speechGets = f.served("speech")
            val old = id(1)
            stop()
            idle("remaining OS row and partial removed") { row(old) == null && noUnfinished() }
            assertArrayEquals(payload(0), firstFile.readBytes())
            assertFalse(File(dir,models[1].name).exists())
            // Resume is deliberately not faked: tap Download again. Only the unfinished file starts anew.
            tap("Download selected models")
            idle("fresh OS row for the second file only") { id(1) >= 0 && id(1) != old && !prefs.contains(models[0].name) }
            f.limit("vad",64)
            val secondFile = File(dir, models[1].name)
            idle("both verified; no active rows or staging",32_000) { secondFile.isFile && noUnfinished() }
            assertArrayEquals(payload(0), firstFile.readBytes())
            assertArrayEquals(payload(1), secondFile.readBytes())
            assertEquals("verified speech file redownloaded", speechGets, f.served("speech"))
            log("Verified 4 MiB model kept byte-for-byte. Immediate explicit retry fetched only the other 4 MiB file; both final outputs verified.")
        } }
    }

    /** Leave the first real OS row live while the later sibling reaches Android's terminal-success
     * state. The ordinary worker is still observing speech, not verifying VAD. */
    private fun completedBehindHeldSpeech(f: Fixture, startSelected: () -> Unit = ::start): Pair<Long, Long> {
        // Permit steady foreground traffic on the held row without ever letting it finish. A
        // single query must observe both actual conditions; do not assume that a byte counter
        // from before the second row finished is still current during Android's startup.
        f.limit("speech", 48)
        f.limit("vad", 64)
        startSelected()
        var first = -1L; var later = -1L
        var last = ""
        idle("one snapshot: speech RUNNING/partial and VAD SUCCESSFUL/full", 32_000) {
            if (first < 0) first = id(0)
            if (later < 0) later = id(1)
            if (first < 0 || later < 0) return@idle false
            val rows = mutableMapOf<Long, Triple<Int, Int, Long>>()
            dm.query(DownloadManager.Query().setFilterById(first, later))?.use { c ->
                while (c.moveToNext()) {
                    rows[c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))] = Triple(
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)))
                }
            }
            val speech = rows[first]; val vad = rows[later]
            val evidence = "speech=" + speech + "; VAD=" + vad
            if (evidence != last) { log("OS precondition (status, reason, bytes): " + evidence); last = evidence }
            speech != null && speech.first == DownloadManager.STATUS_RUNNING && speech.third in 1L until models[0].bytes &&
                vad != null && vad.first == DownloadManager.STATUS_SUCCESSFUL && vad.third == models[1].bytes
        }
        assertEquals("held speech still belongs to this attempt", first, id(0))
        assertFalse("candidate is not already an installed file", File(dir, models[1].name).exists())
        assertEquals(later, id(1))
        log("Before Stop: speech row partial; later VAD row SUCCESSFUL with " + models[1].bytes + " bytes, not installed.")
        return first to later
    }

    private fun awaitStopped(first: Long, later: Long) {
        val vm = (ctx.applicationContext as StudioApplication).studio
        idle("Stop released both rows, staging, journal and active UI", 32_000) {
            !vm.state.value.downloading && !vm.state.value.downloadStopping &&
                row(first) == null && row(later) == null && noUnfinished()
        }
    }

    @Test fun stopKeepsVerifiedCompletedLaterSiblingWithoutAnotherGet() {
        launch().use { Fixture().use { f ->
            val (first, later) = completedBehindHeldSpeech(f)
            val vadGets = f.served("vad")
            assertTrue(vadGets > 0)
            stop(); awaitStopped(first, later)
            val vad = File(dir, models[1].name)
            assertTrue("Stop deleted the completed, pin-matching later sibling", vad.isFile)
            assertArrayEquals(payload(1), vad.readBytes())
            assertFalse(File(dir, models[0].name).exists())
            val vm = (ctx.applicationContext as StudioApplication).studio
            assertNull(vm.state.value.error)
            tap("Download selected models")
            idle("fresh transfer for unfinished speech only") {
                id(0) >= 0 && id(0) != first && !prefs.contains(models[1].name)
            }
            f.limit("speech", 64)
            idle("retry completed the pair", 32_000) {
                !vm.state.value.downloading && File(dir, models[0].name).isFile && noUnfinished()
            }
            assertArrayEquals(payload(0), File(dir, models[0].name).readBytes())
            assertArrayEquals(payload(1), vad.readBytes())
            assertEquals("VAD must not be fetched a second time", vadGets, f.served("vad"))
            log("Confirmed Stop saved the completed later sibling after pin check; explicit retry fetched speech only. VAD HTTP GET count=" + vadGets)
        } }
    }

    @Test fun stopRejectsSameLengthBadCompletedLaterSibling() {
        launch().use { Fixture(corruptVad = true).use { f ->
            val (first, later) = completedBehindHeldSpeech(f)
            stop(); awaitStopped(first, later)
            assertFalse(models.any { File(dir, it.name).exists() })
            val result = (ctx.applicationContext as StudioApplication).studio.state.value
            assertTrue("Stop did not explain the bad completed payload: " + result.error, result.error.orEmpty().contains("did not pass verification"))
            assertTrue(result.info.orEmpty().contains("stopped", ignoreCase = true))
            text(requireNotNull(result.error))
            log("Same-length wrong VAD reached real OS SUCCESSFUL; Stop verified/rejected it, neither model installed, failure visible.")
        } }
    }

    @Test fun stopCannotOverwriteNewDestinationWithCompletedSibling() {
        launch().use { Fixture().use { f ->
            val (first, later) = completedBehindHeldSpeech(f)
            val vad = File(dir, models[1].name)
            val replacement = "newer-unapproved-local-file".toByteArray(Charsets.UTF_8)
            vad.writeBytes(replacement)
            stop(); awaitStopped(first, later)
            assertFalse(File(dir, models[0].name).exists())
            assertArrayEquals(replacement, vad.readBytes())
            val result = (ctx.applicationContext as StudioApplication).studio.state.value
            assertTrue("Stop silently accepted a conflicting destination: " + result.error,
                result.error.orEmpty().contains("changed while downloading"))
            assertTrue(result.info.orEmpty().contains("stopped", ignoreCase = true))
            text(requireNotNull(result.error))
            log("Pin-valid completed VAD was not allowed to replace a newer unreviewed local file. Stop kept its exact bytes.")
        } }
    }

    private fun sendHome() {
        assertTrue(ins.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME))
        idle("launcher in front") {
            val owner = ins.uiAutomation.rootInActiveWindow?.packageName?.toString()
            owner != null && owner != ctx.packageName
        }
    }

    private fun returnToApp() {
        val vm = (ctx.applicationContext as StudioApplication).studio
        ctx.startActivity(requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        idle("ordinary launcher return to RESUMED Studio with the original process controller") {
            var resumed = false
            ins.runOnMainSync {
                resumed = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                    .any { it is MainActivity && (it.application as StudioApplication).studio === vm }
            }
            resumed && ins.uiAutomation.rootInActiveWindow?.packageName?.toString() == ctx.packageName
        }
    }

    /** Only the clock expiry is controlled. The OS transfers, launcher transition, process,
     * Activity, normal app observer, pin checks and Stop buttons are real. Do not change
     * Android's device-wide six-hour limit or make foreground return start another GET. */
    private fun detachBehindHome(f: Fixture): Pair<Long,Long> {
        start()
        val vm = (ctx.applicationContext as StudioApplication).studio
        idle("both selected OS rows transferring, service tracking") {
            id(0) >= 0 && id(1) >= 0 && (row(id(0)) ?: 0) > 0 && (row(id(1)) ?: 0) > 0 &&
                StudioBackgroundService.tracking.value
        }
        val ids = id(0) to id(1)
        sendHome()
        // The same controller method called by StudioBackgroundService.onTimeout on API 35.
        // The six-hour platform dispatch itself is intentionally not accelerated or claimed.
        ins.runOnMainSync { vm.backgroundTimeLimit(download = true) }
        idle("tracker detached behind launcher; Android still has the same two rows") {
            !vm.state.value.downloading && !StudioBackgroundService.tracking.value &&
                id(0) == ids.first && id(1) == ids.second &&
                row(ids.first) != null && row(ids.second) != null &&
                ins.uiAutomation.rootInActiveWindow?.packageName != ctx.packageName
        }
        assertEquals(1, f.served("speech")); assertEquals(1, f.served("vad"))
        log("Controlled download-tracker timeout behind Home; same live OS IDs " + ids +
            "; foreground-service tracker inactive. Android timeout policy unchanged.")
        return ids
    }

    private fun awaitBothSuccessful(ids: Pair<Long,Long>) {
        idle("both detached Android rows SUCCESSFUL/full in one query", 32_000) {
            var complete = 0
            dm.query(DownloadManager.Query().setFilterById(ids.first, ids.second))?.use { c ->
                while(c.moveToNext()) {
                    if(c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL &&
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)) == models[0].bytes) complete++
                }
            }
            complete == 2
        }
        assertTrue("no background reattachment or early install", models.none { File(dir,it.name).exists() })
        log("Detached OS snapshot: original IDs " + ids + " both SUCCESSFUL at " + models[0].bytes + " bytes; neither installed before foreground return.")
    }

    @Test fun foregroundReturnRestoresActiveTrackingAndStop() {
        launch().use { Fixture().use { f ->
            val ids = detachBehindHome(f)
            val vm = (ctx.applicationContext as StudioApplication).studio
            // A separate, legacy-journaled catalog row isn't part of the two selected files.
            val otherModel = StudioTranslationModel.file
            val otherFile = File(dir,otherModel.name + ".part")
            val other = dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37371/other"))
                .setDestinationUri(Uri.fromFile(otherFile)))
            try {
                assertTrue(prefs.edit().putLong(otherModel.name,other).commit())
                val before = requireNotNull(row(ids.first))
                f.limit("speech", 48)
                idle("real Android byte movement while Studio observer is detached") {
                    !vm.state.value.downloading && (row(ids.first) ?: -1L) > before + 131_072
                }
                val after = requireNotNull(row(ids.first))
                val originalJobStart = vm.state.value.jobStartedMs
                returnToApp()
                idle("automatic live tracker after foreground return, without another Download tap", 12_000) {
                    vm.state.value.downloading && id(0) == ids.first && id(1) == ids.second
                }
                live() // This launcher return restores Pipeline; its heading is not a navigation button.
                assertEquals("same logical job across tracker detachment", originalJobStart, vm.state.value.jobStartedMs)
                assertTrue(vm.state.value.jobTrace.any { it.label == "Reconnecting to existing Android downloads" })
                assertFalse("return must not relaunch a foreground service", StudioBackgroundService.tracking.value)
                // Same callback as a delayed permission result; do not actually change permission.
                ins.runOnMainSync { vm.trackRunningJob() }
                SystemClock.sleep(1_300)
                assertFalse("old notification result relaunched the expired service", StudioBackgroundService.tracking.value)
                assertEquals(1, f.served("speech")); assertEquals(1, f.served("vad"))
                stop()
                idle("Stop affects only the retired watcher's original selection", 32_000) {
                    !vm.state.value.downloading && !vm.state.value.downloadStopping &&
                        row(ids.first) == null && row(ids.second) == null && models.none { prefs.contains(it.name) } &&
                        dir.listFiles().orEmpty().none { p -> p.name.endsWith(".part") && models.any { p.name.startsWith(it.name + ".") } }
                }
                assertNotNull("Stop touched a separately journaled translator row",row(other))
                assertEquals(other,prefs.getLong(otherModel.name,-1))
                sendHome(); returnToApp()
                SystemClock.sleep(1_300) // exceed the observer's one-second polling interval
                assertFalse("generic resume restarted a different pending group",vm.state.value.downloading)
                assertNotNull(row(other)); assertEquals(other,prefs.getLong(otherModel.name,-1))
                assertEquals(1, f.served("speech")); assertEquals(1, f.served("vad"))
                log("Warm return reattached both original rows after detached bytes " + before + " -> " + after +
                    "; Stop removed both but left another journaled translator row. Second return did not retry; one GET each.")
            } finally { dm.remove(other); prefs.edit().remove(otherModel.name).commit() }
        } }
    }

    @Test fun foregroundReturnVerifiesCompletedRowsAfterTimeout() {
        launch().use { Fixture().use { f ->
            val ids = detachBehindHome(f)
            f.limit("speech", 64); f.limit("vad", 64)
            awaitBothSuccessful(ids)
            val vm = (ctx.applicationContext as StudioApplication).studio
            returnToApp()
            idle("automatic pin verification and cleanup after foreground return", 12_000) {
                !vm.state.value.downloading && noUnfinished() && models.all { File(dir,it.name).isFile }
            }
            models.forEachIndexed { i, m -> assertArrayEquals(payload(i), File(dir,m.name).readBytes()) }
            assertNull(row(ids.first)); assertNull(row(ids.second)); assertNull(vm.state.value.error)
            assertFalse(StudioBackgroundService.tracking.value)
            assertEquals(1, f.served("speech")); assertEquals(1, f.served("vad"))
            log("Both Android rows finished while detached; warm return verified and published both 4 MiB pins without a tap, extra GET or FGS.")
        } }
    }

    @Test fun queuedConfirmedStopWinsAsTimeoutTrackerRetires() {
        launch().use { Fixture().use { f ->
            val (first, later) = completedBehindHeldSpeech(f) {
                // With a Compose test clock dispatch and settle the actual navigation/button
                // actions through that same clock. Don't race an accessibility event against it.
                delayedClickUi.onNode(hasText("Pipeline") and hasClickAction()).performClick()
                delayedClickUi.onNode(hasText("Download selected models") and hasClickAction()).performClick()
            }
            delayedClickUi.onNode(hasText("Stop downloads") and hasClickAction()).performClick()
            // Resolve the actual positive button, not the view-model Stop method. Delay dispatch
            // across the old tracker’s retirement and the real Activity pre-resume boundary.
            val click = requireNotNull(delayedClickUi.onNode(hasText("Discard unfinished") and hasClickAction())
                .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            val vm = (ctx.applicationContext as StudioApplication).studio
            val before = f.served("speech") to f.served("vad")
            // Let the real worker, Main looper and service finish detaching behind Home. At
            // actual Activity pre-resume dispatch the queued positive action, before Studio's
            // RESUMED collector can reattach. Do not block the UI thread to manufacture a gap.
            sendHome()
            ins.runOnMainSync { vm.backgroundTimeLimit(download = true) }
            idle("old tracker and notification detached behind Home, both original OS rows intact") {
                !vm.state.value.downloading && !StudioBackgroundService.tracking.value &&
                    row(first) != null && row(later) != null
            }
            val app = ctx.applicationContext as android.app.Application
            val delivered = AtomicBoolean(false)
            val accepted = AtomicBoolean(false)
            val callback = object : android.app.Application.ActivityLifecycleCallbacks {
                override fun onActivityPreResumed(a: android.app.Activity) {
                    if (a is MainActivity && delivered.compareAndSet(false,true)) accepted.set(click())
                }
                override fun onActivityCreated(a:android.app.Activity, state:android.os.Bundle?) {}
                override fun onActivityStarted(a:android.app.Activity) {}
                override fun onActivityResumed(a:android.app.Activity) {}
                override fun onActivityPaused(a:android.app.Activity) {}
                override fun onActivityStopped(a:android.app.Activity) {}
                override fun onActivitySaveInstanceState(a:android.app.Activity, state:android.os.Bundle) {}
                override fun onActivityDestroyed(a:android.app.Activity) {}
            }
            app.registerActivityLifecycleCallbacks(callback)
            try { returnToApp() } finally { app.unregisterActivityLifecycleCallbacks(callback) }
            assertTrue("positive Compose action actually dispatched at Activity pre-resume",delivered.get() && accepted.get())
            log("Resolved positive Discard unfinished button ran at actual pre-resume, after confirmed detachment but before Studio RESUMED recovery.")
            awaitStopped(first,later)
            assertArrayEquals(payload(1),File(dir,models[1].name).readBytes())
            assertFalse(File(dir,models[0].name).exists()); assertNull(vm.state.value.error)
            sendHome(); returnToApp(); SystemClock.sleep(1_300)
            assertFalse(vm.state.value.downloading); assertTrue(noUnfinished())
            assertEquals(before, f.served("speech") to f.served("vad"))
            log("Queued positive Stop won handoff, kept pin-verified VAD, discarded speech, neither originally selected file refetched.")
        } }
    }

    @Test fun confirmedStopAtTrackerTimeoutStillSettlesTheCompletedSibling() {
        launch().use { Fixture().use { f ->
            val (first, later) = completedBehindHeldSpeech(f)
            val before = f.served("speech") to f.served("vad")
            val vm = (ctx.applicationContext as StudioApplication).studio
            val fired = AtomicBoolean(false)
            // Deliver the controller's deadline callback exactly when the ordinary positive
            // Stop button has been admitted; do not shorten the system service budget.
            val probe = CoroutineScope(Dispatchers.Main.immediate).launch {
                vm.state.first { it.downloadStopping }
                vm.backgroundTimeLimit(download = true)
                fired.set(true)
            }
            try {
                stop()
                idle("timeout handler received confirmed Stop") { fired.get() }
                awaitStopped(first,later)
                assertArrayEquals(payload(1),File(dir,models[1].name).readBytes())
                assertFalse(File(dir,models[0].name).exists())
                assertNull(vm.state.value.error)
                sendHome(); returnToApp(); SystemClock.sleep(1_300)
                assertFalse(vm.state.value.downloading); assertTrue(noUnfinished())
                assertEquals(before,f.served("speech") to f.served("vad"))
                log("Deadline overlapped admitted Stop; unfinished speech discarded; completed VAD pin verified and kept; return did not revive the group.")
            } finally { probe.cancel() }
        } }
    }

    @Test fun foregroundReturnKeepsAnEarlierHttpFailure() {
        launch().use { Fixture(failSpeech = true).use { f ->
            tap("Pipeline"); tap("Download selected models")
            val vm = (ctx.applicationContext as StudioApplication).studio
            idle("first HTTP 404 consumed before detachment; sibling really transferring") {
                !prefs.contains(models[0].name) && id(1) >= 0 && (row(id(1)) ?: 0) > 0 &&
                    f.served("speech") == 1 && vm.state.value.downloading && StudioBackgroundService.tracking.value
            }
            val remaining = id(1)
            sendHome()
            ins.runOnMainSync { vm.backgroundTimeLimit(download = true) }
            idle("second row still owned by Android while tracker inactive") {
                !vm.state.value.downloading && !StudioBackgroundService.tracking.value && id(1) == remaining
            }
            f.limit("vad",64)
            idle("remaining detached row genuinely SUCCESSFUL/full") {
                dm.query(DownloadManager.Query().setFilterById(remaining))?.use { c ->
                    c.moveToFirst() && c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) == DownloadManager.STATUS_SUCCESSFUL &&
                        c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)) == models[1].bytes
                } == true
            }
            assertFalse(File(dir,models[1].name).exists())
            returnToApp()
            idle("foreground return retained the cleared first file's HTTP 404 and published only the healthy sibling",12_000) {
                !vm.state.value.downloading && noUnfinished() && File(dir,models[1].name).isFile &&
                    vm.state.value.error.orEmpty().contains("HTTP 404")
            }
            assertFalse(vm.state.value.modelsReady); assertFalse(File(dir,models[0].name).exists())
            assertArrayEquals(payload(1),File(dir,models[1].name).readBytes()); assertNull(row(remaining))
            assertEquals(1,f.served("speech")); assertEquals(1,f.served("vad"))
            log("Original HTTP 404 survived tracker timeout and warm return; detached VAD finished and passed its pin; neither file re-requested.")
        } }
    }

    @Test fun foregroundReturnCannotOverwriteNewLocalFileAfterTimeout() {
        launch().use { Fixture().use { f ->
            val ids = detachBehindHome(f)
            f.limit("speech",64); f.limit("vad",64)
            awaitBothSuccessful(ids)
            val target = File(dir,models[0].name)
            val local = "not-the-file-approved-for-replacement".toByteArray(Charsets.US_ASCII)
            target.writeBytes(local)
            val vm = (ctx.applicationContext as StudioApplication).studio
            returnToApp()
            idle("foreground return resolves the conflict while checking the independent sibling", 12_000) {
                !vm.state.value.downloading && noUnfinished() && File(dir,models[1].name).isFile &&
                    vm.state.value.error.orEmpty().contains("changed while downloading")
            }
            assertArrayEquals(local, target.readBytes())
            assertArrayEquals(payload(1), File(dir,models[1].name).readBytes())
            assertNull(row(ids.first)); assertNull(row(ids.second))
            assertEquals(1, f.served("speech")); assertEquals(1, f.served("vad"))
            assertFalse(StudioBackgroundService.tracking.value)
            log("Warm return kept newly appeared local speech bytes, exposed replacement conflict, and verified VAD; one GET each.")
        } }
    }

    @Test fun failedFileDoesNotHideItsStillTransferringSibling() {
        launch().use { _ -> Fixture(failSpeech = true).use {
            tap("Pipeline"); tap("Download selected models")
            // A real HTTP 404 on the first of two queued files. Wait until the observer has
            // consumed the failed row, not just until the second request was enqueued.
            idle("first failure consumed, sibling still transferring") {
                id(0) < 0 && id(1) >= 0 && (row(id(1)) ?: 0L) > 0
            }
            val surviving = id(1)
            live()
            tap("Studio"); live()
            stop()
            idle("still-running sibling actually stopped after the earlier file failed") {
                row(surviving) == null && noUnfinished()
            }
            assertFalse(models.any { File(dir, it.name).exists() })
            log("HTTP 404 on the first request did not hide its still-transferring sibling; Stop removed the survivor.")
        } }
    }

    @Test fun goodSiblingPublishesWithoutClearingTheFirstHttpFailure() {
        launch().use { _ -> Fixture(failSpeech = true).use { f ->
            tap("Pipeline"); tap("Download selected models")
            idle("failed first file, second Android row importing bytes") {
                id(0) < 0 && id(1) >= 0 && (row(id(1)) ?: 0L) > 0
            }
            f.limit("vad",64)
            val surviving = File(dir, models[1].name)
            val vm = (ctx.applicationContext as StudioApplication).studio
            idle("second file verified and original failure reported",32_000) {
                !vm.state.value.downloading && vm.state.value.error.orEmpty().contains("HTTP 404") &&
                    surviving.isFile && noUnfinished()
            }
            assertArrayEquals(payload(1), surviving.readBytes())
            assertFalse(File(dir, models[0].name).exists())
            assertFalse(vm.state.value.modelsReady)
            log("The 4 MiB healthy sibling verified; the earlier HTTP 404 remained the result instead of a false models-ready state.")
        } }
    }

    @Test fun existingFixedPathTransferReattachesAndStops() {
        requireFixture()
        Fixture().use { _ ->
            // Model transfer identity persisted by the preceding app version: Long ID, no per-attempt token.
            val partial = File(dir, models[0].name + ".part")
            val transfer = dm.enqueue(DownloadManager.Request(Uri.parse(models[0].url)).setDestinationUri(Uri.fromFile(partial)))
            try {
                assertTrue(prefs.edit().putLong(models[0].name, transfer).commit())
                idle("legacy transfer already running before Activity launch") { (row(transfer) ?: 0L) > 0 }
                if (InstrumentationRegistry.getArguments().getString("rowSpace") == "inspect") {
                    val view = AndroidRowSpaceProbe(ctx, dir).sample(models[0])
                    log(view.report("legacy-fixed"))
                    assertEquals(transfer, view.row?.id); assertNull(view.journal.source); assertNull(view.journal.token)
                    assertTrue(view.finding().startsWith("HOLD_"))
                    if (view.join == "FIXED") assertEquals(Uri.fromFile(partial).toString(), view.row?.localUri)
                }
                launch().use {
                    live(); tap("Pipeline"); live()
                    stop()
                    idle("the original legacy row and its fixed staging file removed") {
                        row(transfer) == null && !partial.exists() && noUnfinished()
                    }
                    assertFalse(File(dir, models[0].name).exists())
                    log("Already-running pre-upgrade transfer reattached on normal app entry and stopped; no duplicate or installed partial.")
                }
            } finally { dm.remove(transfer) }
        }
    }


    @Test fun failedParkedStopWriteNeedsFreshPositiveAction() {
        launch().use { Fixture().use { f ->
            val ids=detachBehindHome(f)
            returnToApp(); live()
            val vm=(ctx.applicationContext as StudioApplication).studio
            val base=File(ctx.noBackupFilesDir,"studio-parked-download-v1.json")
            assertTrue("park was durable before returning",base.isFile)
            val pending=File(base.path + ".new")
            val witness=File(pending,"nonempty-qa-directory")
            check(pending.mkdir()); witness.writeText("do not replace this failed write target")
            try {
                stop()
                idle("real positive action could not be committed; original job kept running") {
                    vm.state.value.downloading && !vm.state.value.downloadStopping &&
                        vm.state.value.error.orEmpty().contains("Stop could not be confirmed")
                }
                assertNotNull(row(ids.first)); assertNotNull(row(ids.second))
                assertFalse("a failed write must not leave Stop in the durable receipt",
                    org.json.JSONObject(base.readText()).getBoolean("stop"))
                assertTrue(witness.isFile)
            } finally { check(witness.delete()); check(pending.delete()) }
            // A second real positive action, not a cached in-memory true, is required.
            stop()
            idle("explicit retry of Stop closes selected rows and durable receipt",32_000) {
                !vm.state.value.downloading && row(ids.first)==null && row(ids.second)==null && noUnfinished() && !base.exists()
            }
            assertEquals(1,f.served("speech")); assertEquals(1,f.served("vad"))
            assertTrue(models.none { File(dir,it.name).exists() })
            log("Faulted the private receipt write after park. First positive left stop=false and original Android rows intact; second positive settled both with no repeat GET.")
        } }
    }

    private val coldCase get() = requireNotNull(InstrumentationRegistry.getArguments().getString("coldCase")).also {
        check(it in setOf("stop","complete","conflict","error","admitted","swapped"))
    }
    private val coldEvidence get() = ctx.getSharedPreferences("qa_cold_download_evidence", 0)
    private val coldConflict get() = "independent-local-speech-after-selection".toByteArray(Charsets.US_ASCII)
    private fun coldRow(id: Long): Pair<Int,Long>? = dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
        if (!c.moveToFirst()) null else c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)) to
            c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
    }

    private fun coldUriPair(id: Long): Pair<String?,String?>? = dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
        if (!c.moveToFirst()) null else c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)) to
            c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
    }

    /** Independently hosted fixture/data and two real processes. The host kills the exact target
     * PID only after this checkpoint. Normal test completion here is an infrastructure failure. */
    @Test fun coldPrepareForHostDeath() {
        val mode = coldCase
        launch().use {
            if (mode == "admitted") {
                delayedClickUi.onNode(hasText("Pipeline") and hasClickAction()).performClick()
                delayedClickUi.onNode(hasText("Download selected models") and hasClickAction()).performClick()
            } else {
                tap("Pipeline"); tap("Download selected models")
            }
            val vm = (ctx.applicationContext as StudioApplication).studio
            idle("Android tracker active with real rows before cold case " + mode,40_000) {
                vm.state.value.downloading && StudioBackgroundService.tracking.value && id(1) > 0 &&
                    (row(id(1)) ?: 0L) > 0 && (if (mode == "error")
                       !prefs.contains(models[0].name) && vm.state.value.jobTrace.any { it.label.startsWith("Download incomplete") }
                    else id(0) > 0 && (row(id(0)) ?: 0L) > 0)
            }
            val speech = id(0); val vad = id(1); val start = vm.state.value.jobStartedMs
            // Resolve a real dialog's positive action while the UI is active, as in
            // queuedConfirmedStopWinsAsTimeoutTrackerRetires. Never call the VM's Stop method.
            val positive = if (mode == "admitted") {
                delayedClickUi.onNode(hasText("Stop downloads") and hasClickAction()).performClick()
                requireNotNull(delayedClickUi.onNode(hasText("Discard unfinished") and hasClickAction())
                    .fetchSemanticsNode().config[SemanticsActions.OnClick].action)
            } else null
            sendHome()
            // Exercise the normal timeout handler, not Android's actual six-hour policy.
            ins.runOnMainSync { vm.backgroundTimeLimit(download = true) }
            idle("parked behind Home with system rows, no Studio tracker",20_000) {
                !vm.state.value.downloading && !StudioBackgroundService.tracking.value &&
                    coldRow(vad)?.first == DownloadManager.STATUS_RUNNING &&
                    (mode == "error" || coldRow(speech)?.first == DownloadManager.STATUS_RUNNING) &&
                    ins.uiAutomation.rootInActiveWindow?.packageName?.toString() != ctx.packageName
            }
            val other = if (mode in setOf("stop","admitted","swapped")) {
                val m = StudioTranslationModel.file
                val otherId = dm.enqueue(DownloadManager.Request(Uri.parse("http://127.0.0.1:37371/other"))
                    .setDestinationUri(Uri.fromFile(File(dir,m.name + ".part"))))
                check(prefs.edit().putLong(m.name,otherId).commit())
                idle("separate legacy translator row really transferring") { (row(otherId) ?: 0L) > 0 }
                otherId
            } else -1L
            if (mode == "conflict") File(dir, models[0].name).writeBytes(coldConflict)
            val pid = android.os.Process.myPid()
            val bytes = if (speech > 0) requireNotNull(row(speech)) else 0L
            val speechId = if (speech > 0) prefs.getString("stage:" + models[0].name,null) else null
            val vadId = requireNotNull(prefs.getString("stage:" + models[1].name,null))
            check(coldEvidence.edit().putString("case",mode).putInt("pid",pid).putLong("speech",speech)
                .putLong("vad",vad).putLong("other",other).putLong("bytes",bytes).putLong("started",start)
                .putString("speechStage",speechId).putString("vadStage",vadId).commit())
            log("COLD prepared " + mode + " parked PID=" + pid + ", selected rows " + speech + "/" + vad +
                ", speech bytes=" + bytes + ", separate=" + other + ", job start=" + start)
            val marker = File(ctx.filesDir,"qa-cold-ready")
            fun markReadyForDeath() {
                marker.outputStream().use { s ->
                    s.write(pid.toString().toByteArray(Charsets.US_ASCII)); s.fd.sync()
                }
            }
            if (mode != "admitted") {
                markReadyForDeath()
                SystemClock.sleep(120_000)
                fail("Host did not actually kill the parked process")
            } else {
                val click = requireNotNull(positive)
                val app = ctx.applicationContext as android.app.Application
                val delivered = AtomicBoolean(false)
                val dispatching = AtomicBoolean(false)
                val dispatcherThread = AtomicReference<Thread?>(null)
                val observerFailure = AtomicReference<Throwable?>(null)
                check(!vm.state.value.downloading && !vm.state.value.downloadStopping &&
                    !StudioBackgroundService.tracking.value)
                // Install the observer *before* delivering the queued positive action.
                // Unconfined + UNDISPATCHED allows the StateFlow emission to be observed
                // on the emitting thread, inline before the Stop call wakes the parked
                // tracker. We fail if it is not synchronous in the actual pre-resume
                // callback, or if either original row has already settled.
                val probe = CoroutineScope(Dispatchers.Unconfined).launch(start = CoroutineStart.UNDISPATCHED) {
                    vm.state.first { it.downloadStopping }
                    runCatching {
                        check(dispatching.get() && Thread.currentThread() === dispatcherThread.get()) {
                            "downloadStopping was not observed inside the actual positive action dispatch"
                        }
                        check(android.os.Looper.myLooper() == android.os.Looper.getMainLooper())
                        check(vm.state.value.downloading && vm.state.value.downloadStopping &&
                            vm.state.value.jobStartedMs == start && !StudioBackgroundService.tracking.value)
                        check(id(0) == speech && id(1) == vad && prefs.getLong(StudioTranslationModel.file.name,-1L) == other)
                        check(prefs.getString("stage:" + models[0].name,null) == speechId &&
                            prefs.getString("stage:" + models[1].name,null) == vadId)
                        check(listOf(speech,vad,other).all { original ->
                            coldRow(original)?.let { status ->
                                status.first == DownloadManager.STATUS_RUNNING && status.second in 1L until 4_194_304L
                            } == true
                        }) { "Positive action was admitted after an original row settled" }
                        check(models.none { File(dir,it.name).exists() })
                        // Persist QA evidence separately; the app must preserve its own Stop intent.
                        check(coldEvidence.edit().putBoolean("positiveAdmitted",true).commit())
                        log("COLD admitted actual queued positive action on original parked controller before wake; rows untouched, PID=" + pid)
                        markReadyForDeath()
                        // Bound this test-only hold. With the emitting call still on the
                        // stack, host death must precede its wake/settlement.
                        SystemClock.sleep(20_000)
                        marker.delete()
                        error("Host did not kill admitted Stop before wake")
                    }.onFailure { observerFailure.set(it) }
                }
                val callback = object : android.app.Application.ActivityLifecycleCallbacks {
                    override fun onActivityPreResumed(a: android.app.Activity) {
                        if (a is MainActivity && delivered.compareAndSet(false,true)) {
                            dispatcherThread.set(Thread.currentThread())
                            dispatching.set(true)
                            try { check(click()) { "Actual positive action not accepted" } }
                            finally { dispatching.set(false) }
                        }
                    }
                    override fun onActivityCreated(a:android.app.Activity, state:android.os.Bundle?) {}
                    override fun onActivityStarted(a:android.app.Activity) {}
                    override fun onActivityResumed(a:android.app.Activity) {}
                    override fun onActivityPaused(a:android.app.Activity) {}
                    override fun onActivityStopped(a:android.app.Activity) {}
                    override fun onActivitySaveInstanceState(a:android.app.Activity, state:android.os.Bundle) {}
                    override fun onActivityDestroyed(a:android.app.Activity) {}
                }
                app.registerActivityLifecycleCallbacks(callback)
                try {
                    returnToApp()
                    observerFailure.get()?.let { throw AssertionError("Admitted Stop checkpoint failed",it) }
                    fail("No synchronous admitted-Stop checkpoint/host death")
                } finally {
                    app.unregisterActivityLifecycleCallbacks(callback)
                    probe.cancel()
                    marker.delete()
                }
            }
        }
    }

    @Test fun coldVerifyAfterHostDeath() {
        requireFixture()
        val mode = coldCase
        assertEquals(mode,coldEvidence.getString("case",null))
        val oldPid = coldEvidence.getInt("pid",-1); val pid = android.os.Process.myPid()
        assertTrue("A fresh process, not Activity recreation",oldPid > 0 && oldPid != pid)
        val speech = coldEvidence.getLong("speech",-1L); val vad = coldEvidence.getLong("vad",-1L)
        val other = coldEvidence.getLong("other",-1L); val bytes = coldEvidence.getLong("bytes",-1L)
        val start = coldEvidence.getLong("started",-1L)
        val keepsOther = mode in setOf("stop","admitted","swapped")
        if (mode == "admitted") assertTrue("Actual positive action was admitted before process death",
            coldEvidence.getBoolean("positiveAdmitted",false))
        try {
            val statusFull = DownloadManager.STATUS_SUCCESSFUL to 4_194_304L
            // No ViewModel yet. Check original OS row IDs and attempt UUIDs before the launcher;
            // ensure it was Android (not UI reconstruction) that transferred bytes while Studio was dead.
            assertEquals(vad,id(1)); assertEquals(coldEvidence.getString("vadStage",null),prefs.getString("stage:" + models[1].name,null))
            if (mode != "error") {
                assertEquals(speech,id(0))
                assertEquals(coldEvidence.getString("speechStage",null),prefs.getString("stage:" + models[0].name,null))
            }
            idle("original OS rows reached post-death checkpoint before fresh app controller",40_000) {
                coldRow(vad) == statusFull && when(mode) {
                    "stop", "admitted", "swapped" -> coldRow(speech)?.let { it.first == DownloadManager.STATUS_RUNNING && it.second > bytes + 131_072L } == true
                    "error" -> speech == -1L && !prefs.contains(models[0].name)
                    else -> coldRow(speech) == statusFull
                }
            }
            val beforeReturn = if (mode != "error") coldRow(speech) else null
            assertFalse(File(dir,models[1].name).exists())
            if (mode == "conflict") assertArrayEquals(coldConflict, File(dir,models[0].name).readBytes())
            else assertFalse(File(dir,models[0].name).exists())
            if (keepsOther) assertNotNull(coldRow(other))
            // The negative control alters only the app's persisted speech ID,
            // never Android's real transfer rows or the other row's ownership.
            val originalSpeechUri = if (mode == "swapped") requireNotNull(coldUriPair(speech)) else null
            val originalOtherUri = if (mode == "swapped") requireNotNull(coldUriPair(other)) else null
            val originalOtherRow = if (mode == "swapped") requireNotNull(coldRow(other)) else null
            if (mode == "swapped") {
                assertEquals(3,setOf(speech,vad,other).size)
                assertEquals(models[0].url,originalSpeechUri?.first)
                assertEquals("http://127.0.0.1:37371/other",originalOtherUri?.first)
                assertNotNull(originalSpeechUri?.second)
                assertNotNull(originalOtherUri?.second)
                assertNotEquals(originalSpeechUri?.second,originalOtherUri?.second)
                assertEquals(other,prefs.getLong(StudioTranslationModel.file.name,-1L))
                assertEquals(DownloadManager.STATUS_RUNNING,originalOtherRow?.first)
                assertTrue(requireNotNull(originalOtherRow).second in 1L until 4_194_304L)
                val unchanged = prefs.all.toMap() - models[0].name
                check(prefs.edit().putLong(models[0].name,other).commit())
                assertEquals(other,id(0))
                assertEquals("Only the speech's OS ID may change; UUID, stage/source and all other prefs unchanged",
                    unchanged,prefs.all.toMap() - models[0].name)
                assertEquals(coldEvidence.getString("speechStage",null),prefs.getString("stage:" + models[0].name,null))
                log("COLD swapped stale speech journal ID " + speech + " -> " + other +
                    " without updating the original source/stage or changing the Android rows")
            }
            log("COLD before launcher " + mode + " old PID=" + oldPid + ", new=" + pid + ", unchanged rows=" + speech + "/" + vad +
                ", speech=" + beforeReturn + ", VAD=" + coldRow(vad) + ", old speech bytes=" + bytes + ", other=" + other)
            // Do not create the application controller from the test. MainActivity creates it in
            // exactly the same way it does for the launcher on the user's phone.
            ctx.startActivity(requireNotNull(ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            idle("fresh MainActivity RESUMED from ordinary launcher intent") {
                var ready = false
                ins.runOnMainSync { ready = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).any { it is MainActivity } }
                ready && ins.uiAutomation.rootInActiveWindow?.packageName?.toString() == ctx.packageName
            }
            lateinit var vm: StudioViewModel
            ins.runOnMainSync { vm = (ctx.applicationContext as StudioApplication).studio }
            if (mode == "swapped") {
                idle("fresh launcher rejects mismatched selection without a recovery click",32_000) {
                    !vm.state.value.downloading && !vm.state.value.downloadStopping &&
                        !vm.state.value.error.isNullOrBlank()
                }
                // A mismatch is not a success. Require a meaningful model-transfer
                // scope/identity issue, not any specific wording of the message.
                val issue = vm.state.value.error.orEmpty()
                assertTrue("No actionable model-transfer mismatch: " + issue,
                    Regex("transfer|download|model|selection|journal|receipt",RegexOption.IGNORE_CASE).containsMatchIn(issue) &&
                    Regex("mismatch|match|scope|identity|invalid|changed|different|conflict|review|recover|inconsistent|verify",
                        RegexOption.IGNORE_CASE).containsMatchIn(issue))
                assertFalse("Scope mismatch falsely reported models ready",vm.state.value.modelsReady)
                assertFalse("Scope mismatch falsely reported model-download success",
                    vm.state.value.info.orEmpty().contains("Model downloads finished",ignoreCase = true))
                assertFalse("Wrong partial or unrelated bytes published as speech",File(dir,models[0].name).exists())
                assertFalse(File(dir,StudioTranslationModel.file.name).exists())
                val installedVad = File(dir,models[1].name)
                if (installedVad.exists()) assertArrayEquals(payload(1),installedVad.readBytes())
                val remainingSpeech = requireNotNull(coldRow(speech))
                val remainingOther = requireNotNull(coldRow(other))
                assertEquals(DownloadManager.STATUS_RUNNING,remainingSpeech.first)
                assertEquals(DownloadManager.STATUS_RUNNING,remainingOther.first)
                assertTrue(remainingSpeech.second in requireNotNull(beforeReturn).second until 4_194_304L)
                assertTrue(remainingOther.second in requireNotNull(originalOtherRow).second until 4_194_304L)
                assertEquals(originalSpeechUri,coldUriPair(speech))
                assertEquals(originalOtherUri,coldUriPair(other))
                assertEquals(other,prefs.getLong(StudioTranslationModel.file.name,-1L))
                assertTrue(File(dir,StudioTranslationModel.file.name + ".part").isFile)
                assertFalse("Rejected scope must not start foreground service",StudioBackgroundService.tracking.value)
                log("COLD swapped scope rejected in fresh PID; genuine speech/translator still intact: " +
                    remainingSpeech + "/" + remainingOther + "; issue=" + issue)
                // A rejected scope need not reconstruct the old job start or
                // publish the healthy sibling; those are valid-scope guarantees.
                return
            }
            if (keepsOther) {
                if (mode == "stop") { live(); text("Stop downloads"); stop() }
                // For the already-admitted case: no post-death click, the launcher
                // must settle the durable Stop, not revive the interrupted transfer.
                idle("confirmed Stop completed for original selection",32_000) {
                    !vm.state.value.downloading && !vm.state.value.downloadStopping && row(speech) == null && row(vad) == null
                }
                assertFalse(File(dir,models[0].name).exists())
                assertArrayEquals(payload(1), File(dir,models[1].name).readBytes())
                assertTrue(models.none { prefs.contains(it.name) })
                assertTrue(dir.listFiles().orEmpty().none { p -> models.any { p.name.startsWith(it.name + ".") } && p.name.endsWith(".part") })
                assertNotNull("Cold Stop discarded a different, separately journaled translator transfer",coldRow(other))
                assertEquals(other,prefs.getLong(StudioTranslationModel.file.name,-1L))
                assertTrue(File(dir, StudioTranslationModel.file.name + ".part").isFile)
                assertNull(vm.state.value.error)
            } else {
                idle("original selected rows settled on fresh main from launcher",40_000) {
                    !vm.state.value.downloading && noUnfinished() && File(dir,models[1].name).isFile && coldRow(vad) == null
                }
                if (speech > 0) assertNull(coldRow(speech))
                assertArrayEquals(payload(1), File(dir,models[1].name).readBytes())
                when(mode) {
                    "complete" -> {
                        assertArrayEquals(payload(0),File(dir,models[0].name).readBytes()); assertNull(vm.state.value.error)
                    }
                    "conflict" -> {
                        assertArrayEquals(coldConflict,File(dir,models[0].name).readBytes())
                        assertTrue("Cold return hid the unapproved file conflict: " + vm.state.value.error,
                            vm.state.value.error.orEmpty().contains("changed while downloading"))
                    }
                    "error" -> {
                        assertFalse(File(dir,models[0].name).exists())
                        assertTrue("Cold return forgot the already-cleared HTTP 404: " + vm.state.value.error,
                            vm.state.value.error.orEmpty().contains("HTTP 404"))
                    }
                }
            }
            assertFalse("cold observation must not start foreground service",StudioBackgroundService.tracking.value)
            log("COLD settled " + mode + " in new PID, selected outputs/cleanup checked; original start=" + start +
                ", returned start=" + vm.state.value.jobStartedMs + ", info=" + vm.state.value.info + ", issue=" + vm.state.value.error)
            assertEquals("same selected operation on this boot", start, vm.state.value.jobStartedMs)
        } finally {
            // This is the separate QA-only fixture row, not a product action.
            // Remove it after survival has been asserted, even if the test failed,
            // so it cannot leak HTTP traffic into later independent cases.
            if (mode == "swapped") {
                // Remove only the known original selected fixture rows after
                // the rejection/survival assertions; never scan all downloads.
                for (fixtureId in listOf(speech,vad).filter { it > 0 }) dm.remove(fixtureId)
            }
            if (keepsOther && other > 0) {
                dm.remove(other)
                val translator = StudioTranslationModel.file.name
                if (prefs.getLong(translator,-1L) == other) prefs.edit().remove(translator).commit()
                File(dir,translator + ".part").delete()
                assertNull("Independent QA translator row was cleaned after observation",coldRow(other))
            }
        }
    }

    /** Bound to emulator loopback. A bounded sender gate makes the background and stop observations deterministic. */
    private class Fixture(private val failSpeech: Boolean = false, private val corruptVad: Boolean = false) : Closeable {
        private val running = AtomicBoolean(true)
        private val levels = ConcurrentHashMap<String, AtomicInteger>()
        private val counts = ConcurrentHashMap<String, AtomicInteger>()
        private val heldHeaders = ConcurrentHashMap.newKeySet<String>()
        private val sentEnd = ConcurrentHashMap<String, AtomicInteger>()
        fun holdHeaders(key: String) { heldHeaders.add(key) }
        fun releaseHeaders(key: String) { heldHeaders.remove(key) }
        fun flushedThrough(key: String) = sentEnd[key]?.get() ?: 0
        private val peers = ConcurrentHashMap.newKeySet<Socket>()
        private val server = ServerSocket().apply {
            reuseAddress = true; bind(java.net.InetSocketAddress(InetAddress.getByName("127.0.0.1"),37371))
        }
        init {
            thread(isDaemon = true) {
                while (running.get()) {
                    val s = try { server.accept() } catch (_: java.io.IOException) { break }
                    peers.add(s)
                    thread(isDaemon = true) {
                        try { s.use { serve(it) } } catch (_: java.io.IOException) { /* expected when a download is removed */ }
                        finally { peers.remove(s) }
                    }
                }
            }
        }
        fun limit(key: String, chunks: Int) { levels.computeIfAbsent(key) { AtomicInteger(9) }.set(chunks) }
        fun served(key: String): Int = counts[key]?.get() ?: 0
        private fun serve(s: Socket) {
            s.soTimeout = 5_000
            val lines = s.getInputStream().bufferedReader(Charsets.US_ASCII)
            val first = lines.readLine()?.split(' ') ?: return
            if (first.size < 3 || first[0] != "GET") return
            val key = first[1].removePrefix("/")
            if (key !in listOf("speech","vad","other","owned")) return
            val headers = mutableMapOf<String,String>()
            while (true) {
                val header = lines.readLine() ?: return
                if (header.isEmpty()) break
                val separator = header.indexOf(':')
                if (separator > 0) headers[header.substring(0,separator).lowercase()] = header.substring(separator+1).trim()
            }
            counts.computeIfAbsent(key) { AtomicInteger() }.incrementAndGet()
            if (key=="owned") {
                val body=ByteArray(513) { ((it*31+11) and 255).toByte() }
                s.getOutputStream().apply {
                    write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Length: 513\r\n\r\n".toByteArray(Charsets.US_ASCII))
                    write(body); flush()
                }; return
            }
            while (running.get() && key in heldHeaders) SystemClock.sleep(15)
            if (!running.get()) return
            val n = levels.computeIfAbsent(key) { AtomicInteger(9) }
            val out = s.getOutputStream()
            if (failSpeech && key == "speech") {
                out.write("HTTP/1.1 404 Not Found\r\nConnection: close\r\nContent-Length: 0\r\n\r\n".toByteArray(Charsets.US_ASCII))
                out.flush(); return
            }
            // A freshly booted emulator can change default networks before the first UI case.
            // Let Android's own downloader resume this neutral fixture rather than inject
            // ERROR_CANNOT_RESUME. This is server-side test data, not an app Pause/Resume path.
            val tag = "\"" + key + (if (key == "vad" && corruptVad) "-bad" else "-v1") + "\""
            val total = 4_194_304
            val range = headers["range"]
            val rawStart = range?.let { Regex("bytes=([0-9]+)-").matchEntire(it)?.groupValues?.get(1)?.toIntOrNull() }
            if (headers["if-match"]?.let { it != tag } == true) {
                out.write("HTTP/1.1 412 Precondition Failed\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)); out.flush(); return
            }
            val useRange = range != null && (headers["if-range"] == null || headers["if-range"] == tag)
            if (useRange && (rawStart == null || rawStart !in 0 until total)) {
                out.write(("HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + total + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").toByteArray(Charsets.US_ASCII)); out.flush(); return
            }
            val offset = if (useRange) requireNotNull(rawStart) else 0
            val status = if (useRange) "206 Partial Content\r\nContent-Range: bytes " + offset + "-" + (total-1) + "/" + total else "200 OK"
            out.write(("HTTP/1.1 " + status + "\r\nConnection: close\r\nContent-Type: application/octet-stream\r\nETag: " + tag +
                "\r\nAccept-Ranges: bytes\r\nContent-Length: " + (total-offset) + "\r\n\r\n").toByteArray(Charsets.US_ASCII))
            val data = ByteArray(65_536) { if (key == "speech") 83.toByte() else if (key == "vad" && corruptVad) 88.toByte() else 86.toByte() }
            for (i in (offset / data.size) until 64) {
                while (running.get() && i >= n.get()) SystemClock.sleep(20)
                if (!running.get()) return
                val skip = if (i == offset / data.size) offset % data.size else 0
                out.write(data,skip,data.size-skip); out.flush()
                sentEnd.computeIfAbsent(key) { AtomicInteger() }.updateAndGet { maxOf(it, (i+1)*data.size) }
                // Leave enough time for DownloadProvider's persisted byte counter, not just TCP completion.
                if (n.get() < 64) SystemClock.sleep(450)
            }
        }
        override fun close() {
            running.set(false); server.close(); peers.forEach { runCatching { it.close() } }
        }
    }
}
