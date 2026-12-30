package com.studiosubtitle

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import android.util.Log
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ
import java.nio.file.attribute.BasicFileAttributes
import java.util.UUID

/** Only the explicit disposable Pipeline button invokes retirement. Observation/opening and
 * process death never create a continuation. The driver may hold an already durable boundary
 * using a private fixed-name signal; the signal supplies no target name or data authority. */
internal class QaRetireAction(private val ctx: Context, private val prefs: SharedPreferences) {
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val busy = MutableStateFlow(false)
    private val arm = File(ctx.filesDir,"qa-retire-arm").toPath()

    // Disposable debug-only UI flag merely chooses the panel. All authority comes from
    // the selected canonical archived job and the independently verified durable intent.
    fun retryEnabled() = prefs.getBoolean("qa_epoch_retry_control",false)
    val retryOutcome = MutableStateFlow("")
    @Synchronized
    fun retryTap() {
        if (busy.value || !retryEnabled() || retryOutcome.value == "Interrupted fixture recovered") return
        busy.value = true
        retryOutcome.value = "Retrying interrupted fixture"
        scope.launch {
            try {
                check(Application.getProcessName() == ctx.applicationInfo.processName)
                OwnedFixtureWorker.requireSupported(android.os.Build.VERSION.SDK_INT)
                check(retryEnabled() && prefs.all["selected"] == true)
                val raw = prefs.getString("generation",null) ?: error("no registered transfer")
                val g = UUID.fromString(raw)
                check(g.toString()==raw)
                BankAndroid.withTerminal(ctx,g) { bank,source ->
                    val exact = bank.pending()
                    val recovered = bank.retry(exact,BankAndroid.terminalPin(),BankAndroid.terminal(source,null,null))
                    check(bank.inspect().key==recovered.key)
                }
                retryOutcome.value = "Interrupted fixture recovered"
            } catch (e: Exception) {
                Log.i("QaEpochRetry","REFUSED "+e.javaClass.simpleName+" "+(e.message ?: "").take(120))
                retryOutcome.value = "Interrupted fixture retry held"
            } finally { busy.value = false }
        }
    }

    private val slot = SlotAction(ctx, prefs)
    val slotIndex = MutableStateFlow(0)
    fun slotEnabled() = slot.enabled()
    @Synchronized
    fun slotTap() {
        val i = slotIndex.value
        if (busy.value || i >= SlotAction.LABELS.size) return
        busy.value = true
        scope.launch {
            try { slot.tap(i); slotIndex.value=i+1 }
            catch (e: Exception) {
                Log.i("QaSlotAction","REFUSED step="+i+" type="+e.javaClass.simpleName+" cause="+(e.message ?: "").take(120))
            } finally { busy.value=false }
        }
    }
    private val repeated = RepeatAction(ctx, prefs)
    val repeatIndex = MutableStateFlow(0)
    fun repeatEnabled() = repeated.enabled()

    @Synchronized
    fun repeatTap() {
        val i = repeatIndex.value
        val trace = repeated.beginTrace(i)
        trace.phase("UI_CALLBACK")
        if (busy.value || i >= RepeatAction.LABELS.size) {
            trace.phase("UI_IGNORED"); trace.close(); return
        }
        busy.value = true
        scope.launch {
            try {
                repeated.tap(i, trace)
                repeatIndex.value = i + 1
                trace.phase("UI_ADVANCED")
            } catch (e: Exception) {
                trace.failed(e)
                Log.i("QaRepeatAction", "REFUSED step=" + i + " reason=" + RepeatTrace.reason(e))
            } finally { trace.close(); busy.value = false }
        }
    }


    private fun receipt(result: String) {
        val file=AtomicFile(File(ctx.filesDir,"qa-retire-result"))
        val stream=file.startWrite()
        try {
            stream.write((Process.myPid().toString()+" "+result+"\n").toByteArray(Charsets.US_ASCII))
            file.finishWrite(stream)
        } catch(t:Throwable) { file.failWrite(stream);throw t }
    }

    // Strictly bounded diagnostic; a malformed arm refuses rather than bypassing a check.
    private fun armed(): String? {
        val a=try { Files.readAttributes(arm,BasicFileAttributes::class.java,NOFOLLOW_LINKS) }
        catch(_:java.nio.file.NoSuchFileException) { return null }
        if(!a.isRegularFile || a.size() !in 1L..16L) throw IOException("invalid retirement barrier")
        val raw=ByteArray(a.size().toInt())
        Files.newInputStream(arm,READ,NOFOLLOW_LINKS).use { input ->
            java.io.DataInputStream(input).readFully(raw)
            if(input.read()!=-1) throw IOException("retirement barrier changed")
        }
        return raw.toString(Charsets.US_ASCII).let {
            if(it !in setOf("INTENT\n","UNLINKED\n","RETIRED\n")) throw IOException("unknown retirement barrier")
            it.trimEnd('\n')
        }
    }

    private fun durable(state: PrivateGenerations.State) {
        val result=when(state) {
            PrivateGenerations.State.RETIRE_INTENT -> "INTENT"
            PrivateGenerations.State.RETIRE_UNLINKED -> "UNLINKED"
            PrivateGenerations.State.RETIRED -> "RETIRED"
            else -> throw IOException("unexpected retirement boundary")
        }
        receipt(result)
        if(armed()==result) {
            val limit=SystemClock.elapsedRealtime()+90_000L
            while(armed()==result) {
                if(SystemClock.elapsedRealtime()>=limit) throw IOException("retirement barrier not released")
                Thread.sleep(50)
            }
            // Only removal can release. Replacement must be handled by a fresh explicit tap.
            if(armed()!=null) throw IOException("retirement barrier replaced")
        }
    }

    @Synchronized
    fun tap() {
        if(busy.value) return
        busy.value=true
        scope.launch {
            try {
                check(Application.getProcessName()==ctx.applicationInfo.processName)
                OwnedFixtureWorker.requireSupported(android.os.Build.VERSION.SDK_INT)
                val raw=prefs.getString("generation",null) ?: error("no registered transfer")
                val generation=UUID.fromString(raw)
                check(raw==generation.toString() && prefs.all["selected"]==true)
                armed() // validate diagnostic setup before changing durable state
                OwnedFixturePublication.retire(ctx.noBackupFilesDir.toPath(),generation,::durable)
                receipt("RETIRED")
            } catch(e:PrivateGenerations.ReadersBusy) {
                receipt("BUSY")
            } catch(e:Exception) {
                Log.i("QaRetireAction","refused "+e.javaClass.simpleName+" "+(e.message ?: "").take(140))
                receipt("REFUSED")
            } finally {
                busy.value=false
            }
        }
    }
}

@Composable
internal fun QaRetireControl(action: QaRetireAction) {
    val working by action.busy.collectAsState()
    if (action.retryEnabled()) {
        val result by action.retryOutcome.collectAsState()
        if (result.isNotEmpty()) Text(result)
        Button(onClick=action::retryTap,enabled=!working && result!="Interrupted fixture recovered") { Text("Retry interrupted fixture") }
    } else if (action.slotEnabled()) {
        val i by action.slotIndex.collectAsState()
        Button(onClick=action::slotTap,enabled=!working && i < SlotAction.LABELS.size) { Text(SlotAction.label(i)) }
    } else if (action.repeatEnabled()) {
        val i by action.repeatIndex.collectAsState()
        Button(onClick=action::repeatTap,enabled=!working && i < RepeatAction.LABELS.size) { Text(RepeatAction.label(i)) }
    } else Button(onClick=action::tap,enabled=!working) { Text("Retire QA predecessor") }
}
