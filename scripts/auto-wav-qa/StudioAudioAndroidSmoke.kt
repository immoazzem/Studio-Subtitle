package com.studiosubtitle

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.provider.MediaStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CancellationException

/** Disposable Android emulator only; never included in a user APK. */
class StudioAudioAndroidSmoke : Instrumentation() {
    override fun onCreate(args: Bundle?) { super.onCreate(args); start() }

    override fun onStart() {
        val result = Bundle()
        try {
            val ctx = targetContext
            val wav = File(ctx.filesDir, "recovery-fixture.wav")
            val samples = 16000
            val pcm = ByteBuffer.allocate(44 + samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            pcm.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVEfmt ".toByteArray())
                .putInt(16).putShort(1).putShort(1).putInt(16000).putInt(32000).putShort(2).putShort(16)
                .put("data".toByteArray()).putInt(samples * 2)
            for (i in 0 until samples) pcm.putShort((i % 128 * 10).toShort())
            wav.writeBytes(pcm.array())
            val source = "Episode.01.日本語.MP4"
            val a = UUID.randomUUID().toString()
            val b = UUID.randomUUID().toString()
            val canceled = UUID.randomUUID().toString()
            val store = StudioAutomaticAudio(ctx)
            try {
                check(store.savedName(a) == null)
                val first = store.save(a, wav, source, {}, {})
                check(first.name == "Episode.01.日本語.wav") { first }
                check(!first.reused)
                check(store.savedName(a) == first.name)
                val again = store.save(a, wav, source, {}, {})
                check(again.reused && again.name == first.name)
                val collision = store.save(b, wav, source, {}, {})
                check(!collision.reused && collision.name != first.name) { collision }
                val prefs = ctx.getSharedPreferences("extracted_audio_receipts", 0)
                val uri = android.net.Uri.parse(checkNotNull(prefs.getString(a, null)))
                val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                check(bytes?.contentEquals(wav.readBytes()) == true)
                runCatching { store.save(canceled, wav, "Canceled.MKV", {}, { throw CancellationException() }) }
                    .onSuccess { error("Cancellation was ignored") }
                    .onFailure { check(it is CancellationException) }
                check(store.savedName(canceled) == null && prefs.getString(canceled, null) == null)
                store.deleteSaved(a)
                check(store.savedName(a) == null)
                check(store.savedName(b) == collision.name)
                check(wav.readBytes().contentEquals(pcm.array()))
                check(store.save(a, wav, source, {}, {}).name == first.name)
            } finally {
                store.deleteSaved(a)
                store.deleteSaved(b)
            }
            result.putString("stream", "PASS: Android saved, reused, and deleted the correct WAV.")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("stream", android.util.Log.getStackTraceString(e))
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
