package com.studiosubtitle

import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import android.util.Log
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File
import java.io.FileDescriptor
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.UUID

/** Disposable Pipeline actions only. Lane state, descriptor and release gate never survive process death.
 * Both lanes use precisely the same logical asset/entry point. No filename/URL/pin from preferences. */
internal class QaReaderLanes(ctx: Context, prefs: SharedPreferences) {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    val lanes=listOf(Lane(ctx,prefs,scope,"A"),Lane(ctx,prefs,scope,"B"))
    class Lane(private val ctx: Context, private val prefs: SharedPreferences, private val scope: CoroutineScope,
               private val name: String) {
        val label=MutableStateFlow("Read QA "+name)
        private var release: CompletableDeferred<Unit>?=null
        fun tap() {
            synchronized(this) {
                when(label.value) {
                    "Read QA "+name -> {
                        label.value="Opening QA "+name
                        val gate=CompletableDeferred<Unit>()
                        release=gate
                        scope.launch { consume(gate) }
                    }
                    "Finish QA "+name -> {
                        label.value="Finishing QA "+name
                        checkNotNull(release).complete(Unit)
                    }
                    else -> Unit
                }
            }
        }
        private fun receipt(body: String) {
            val file=AtomicFile(File(ctx.filesDir,"qa-active-reader-"+name))
            val stream=file.startWrite()
            try {stream.write((Process.myPid().toString()+" "+body+"\n").toByteArray(Charsets.US_ASCII));file.finishWrite(stream)}
            catch(t: Throwable){file.failWrite(stream);throw t}
        }
        private suspend fun consume(gate: CompletableDeferred<Unit>) {
            try {
                val raw=prefs.getString("generation",null) ?: error("no registered transfer")
                val job=UUID.fromString(raw)
                check(raw==job.toString() && prefs.all["selected"]==true)
                val slot=QaReadSelection(ctx,job)
                val disk=StudioStore(ctx)
                lateinit var lastAlias: File
                lateinit var rawFd: FileDescriptor
                val result=StudioSpeechFiles.withModels(ctx.cacheDir,disk.models,disk.legacyModels,
                    listOf(QaReadSelection.logical),{},{_,_->},slot) { directory, current ->
                    current()
                    val descriptor=slot.descriptor()
                    val fd=descriptor.fileDescriptor
                    val alias=File(directory,QaReadSelection.logical.name)
                    lastAlias=alias;rawFd=fd
                    check(Os.readlink(alias.path)=="/proc/self/fd/"+descriptor.fd)
                    val st=Os.fstat(fd)
                    val aliasStat=Os.stat(alias.path)
                    check(OsConstants.S_ISREG(st.st_mode) && st.st_nlink==1L && st.st_size==QaReadPump.SIZE.toLong() &&
                        aliasStat.st_dev==st.st_dev && aliasStat.st_ino==st.st_ino)
                    check(Os.lseek(fd,0L,OsConstants.SEEK_CUR)==0L)
                    val pump=QaReadPump(QaFdInput(fd),slot.pin())
                    val prefix=pump.begin()
                    check(Os.lseek(fd,0L,OsConstants.SEEK_CUR)==QaReadPump.PREFIX.toLong())
                    val identity=st.st_dev.toString()+" "+st.st_ino+" "+st.st_size
                    receipt("HOLD "+identity+" "+QaReadPump.PREFIX+" "+prefix)
                    synchronized(this@Lane){label.value="Finish QA "+name}
                    withTimeout(240_000L){gate.await()}
                    current() // check pinned immutable object, not the current pointer
                    val again=Os.fstat(fd)
                    check(fd===slot.descriptor().fileDescriptor && again.st_dev==st.st_dev && again.st_ino==st.st_ino &&
                        again.st_nlink==1L && Os.lseek(fd,0L,OsConstants.SEEK_CUR)==QaReadPump.PREFIX.toLong())
                    val whole=pump.finish()
                    check(Os.lseek(fd,0L,OsConstants.SEEK_CUR)==QaReadPump.SIZE.toLong())
                    current()
                    "DONE "+identity+" "+QaReadPump.SIZE+" "+whole
                }
                // withModels closes its one underlying descriptor AND removes its native-load alias.
                check(!rawFd.valid() && !Files.exists(lastAlias.toPath(),NOFOLLOW_LINKS))
                receipt(result)
                synchronized(this){release=null;label.value="QA "+name+" done"}
            } catch(e: Exception) {
                Log.i("QaActiveReader","lane="+name+" refused "+e.javaClass.simpleName+" "+(e.message ?: "").take(140))
                receipt("REFUSED")
                synchronized(this){release=null;label.value="QA "+name+" refused"}
            }
        }
    }
}

@Composable
internal fun QaReaderControls(readers: QaReaderLanes) {
    Row {
        for (lane in readers.lanes) {
            val label by lane.label.collectAsState()
            Button(onClick=lane::tap,enabled=label.startsWith("Read QA ") || label.startsWith("Finish QA ")) { Text(label) }
        }
    }
}
