package com.studiosubtitle

import android.content.*
import android.database.Cursor
import android.net.Uri
import android.provider.MediaStore
import java.io.ByteArrayOutputStream
import java.io.File

private const val P = "primary"
private val other = Uri.parse("content://media/external_primary/audio/media/9999")
private val neighbor = byteArrayOf(1,5,9)
private val recording = ByteArray(4197) { (it * 31 + 17).toByte() }
private enum class Read { OK, THROWS, NULL_CURSOR, CURSOR_THROWS }
private data class Doc(val name: String, var pending: Int, var bytes: ByteArray)

private class Provider : ContentResolver() {
    val docs = mutableMapOf(other to Doc("neighbor.wav",0,neighbor.clone()))
    val deleted = mutableListOf<Uri>()
    var refuseDelete = false
    var ordinal = 0
    var nextRead = Read.OK
    var afterPublish = Read.OK
    var opens = 0
    var closes = 0
    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor? {
        require(projection?.toList() == listOf("_display_name","is_pending","_size"))
        val fault = nextRead
        nextRead = Read.OK
        if (fault == Read.THROWS) throw IllegalStateException("synthetic media volume temporarily unavailable")
        if (fault == Read.NULL_CURSOR) return null
        val doc = docs[uri]
        opens++
        return object : Cursor {
            override fun moveToFirst(): Boolean {
                if (fault == Read.CURSOR_THROWS) throw IllegalStateException("synthetic cursor failed")
                return doc != null
            }
            override fun getString(index: Int): String { require(index == 0); return doc!!.name }
            override fun getInt(index: Int): Int { require(index == 1); return doc!!.pending }
            override fun getLong(index: Int): Long { require(index == 2); return doc!!.bytes.size.toLong() }
            override fun close() { closes++ }
        }
    }
    override fun insert(uri: Uri, values: ContentValues): Uri {
        require(uri.toString().endsWith("/external_primary/audio/media"))
        val target = Uri.parse(uri.toString() + "/" + (++ordinal))
        docs[target] = Doc(values.entries.getValue("_display_name") as String,
            values.entries.getValue("is_pending") as Int, byteArrayOf())
        return target
    }
    override fun openOutputStream(uri: Uri, mode: String): ByteArrayOutputStream {
        require(mode == "wt")
        val doc = docs.getValue(uri)
        return object : ByteArrayOutputStream() { override fun close() { super.close(); doc.bytes = toByteArray() } }
    }
    override fun update(uri: Uri, values: ContentValues, selection: String?, args: Array<String>?): Int {
        val doc = docs[uri] ?: return 0
        doc.pending = values.entries.getValue("is_pending") as Int
        nextRead = afterPublish
        afterPublish = Read.OK
        return 1
    }
    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int {
        deleted += uri
        if (refuseDelete) return 0
        return if (docs.remove(uri) != null) 1 else 0
    }
}

private class Prefs : SharedPreferences {
    val values = mutableMapOf<String,String>()
    override fun getString(key: String, fallback: String?) = values[key] ?: fallback
    override fun edit() = object : SharedPreferences.Editor {
        val staged = mutableMapOf<String,String?>()
        override fun putString(key: String, value: String) = apply { staged[key] = value }
        override fun remove(key: String) = apply { staged[key] = null }
        override fun commit(): Boolean {
            for ((k,v) in staged) if (v == null) values.remove(k) else values[k] = v
            return true
        }
    }
}
private class Local : Context() {
    override val contentResolver = Provider()
    val prefs = Prefs()
    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        require(name == "extracted_audio_receipts" && mode == MODE_PRIVATE)
        return prefs
    }
}
private class Case(dir: File, name: String) {
    val ctx = Local()
    val db get() = ctx.contentResolver
    private val source = File(dir, name + ".wav").apply { writeBytes(recording) }
    val receipt get() = ctx.prefs.values[P]
    fun save() = StudioAutomaticAudio(ctx).save(P, source, "clip.mp4", {}, {})
    fun name() = StudioAutomaticAudio(ctx).savedName(P)
    fun create(): Uri {
        val result = save()
        check(result.name == "clip.wav" && !result.reused)
        check(name() == result.name)
        return Uri.parse(checkNotNull(receipt)).also { u ->
            val row = db.docs.getValue(u)
            check(row.pending == 0 && row.bytes.contentEquals(recording))
        }
    }
    fun action(id: String = P, mode: StudioMode = StudioMode.EXTRACT): HostAction =
        HostAction(StudioAutomaticAudio(ctx), ProjectState(Project(id,mode),"clip.wav"))
    fun guards() {
        check(source.readBytes().contentEquals(recording))
        check(db.docs.getValue(other).bytes.contentEquals(neighbor) && other !in db.deleted)
        check(db.opens == db.closes)
    }
}

fun main(args: Array<String>) {
    require(args.size == 2)
    val baseline = when(args[0]) { "original" -> true; "corrected" -> false; else -> error("unrecognized candidate") }
    val where = File(args[1]); check(where.mkdir())
    var cases = 0
    var redDelete = 0
    var redResave = 0
    fun run(title: String, block: (Case) -> Unit) {
        val f = Case(where,title)
        block(f); f.guards()
        println("PASS observed " + title); cases++
    }

    for (fault in listOf(Read.THROWS,Read.NULL_CURSOR,Read.CURSOR_THROWS)) {
        run("delete_" + fault) { f ->
            val u = f.create()
            // A successful inspection already displayed the Delete action before this transient failure.
            val action = f.action()
            f.db.nextRead = fault
            action.deleteExtractedWav(P)
            check(f.db.docs.getValue(u).bytes.contentEquals(recording) && f.db.deleted.isEmpty())
            if (baseline) {
                check(f.receipt == null && action.state.savedExtractedWav == null &&
                      action.state.error == null && action.state.info?.contains("WAV deleted") == true)
                redDelete++
            } else {
                check(f.receipt == u.toString() && action.state.savedExtractedWav == "clip.wav" &&
                      action.state.error != null && action.state.info == null)
                check(f.name() == "clip.wav")
                val again = f.action(); again.deleteExtractedWav(P)
                check(again.state.info?.contains("WAV deleted") == true && again.state.error == null)
                check(f.receipt == null && u !in f.db.docs && f.db.deleted == listOf(u))
            }
        }
        run("resave_" + fault) { f ->
            val u = f.create()
            f.db.nextRead = fault
            val attempt = runCatching { f.save() }
            check(f.db.docs.getValue(u).bytes.contentEquals(recording) && f.db.deleted.isEmpty())
            if (baseline) {
                check(!attempt.getOrThrow().reused && f.db.ordinal == 2 && f.receipt != u.toString())
                val second = Uri.parse(checkNotNull(f.receipt))
                check(f.db.docs.getValue(second).bytes.contentEquals(recording)); redResave++
            } else {
                check(attempt.isFailure && f.receipt == u.toString() && f.db.ordinal == 1)
                check(f.save().reused && f.db.ordinal == 1 && f.receipt == u.toString())
            }
        }
    }
    run("confirmed_present") { f ->
        val u = f.create(); val a = f.action(); a.deleteExtractedWav(P)
        check(a.state.info?.contains("WAV deleted") == true && a.state.error == null)
        check(f.receipt == null && u !in f.db.docs && f.db.deleted == listOf(u))
    }
    run("confirmed_absent") { f ->
        val u = f.create(); f.db.docs.remove(u)
        val a = f.action(); a.deleteExtractedWav(P)
        check(a.state.error == null && f.receipt == null && f.db.deleted.isEmpty())
    }
    run("refused_delete") { f ->
        val u = f.create(); f.db.refuseDelete = true
        val a = f.action(); a.deleteExtractedWav(P)
        check(a.state.error != null && a.state.info == null && f.receipt == u.toString() && u in f.db.docs)
        f.db.refuseDelete = false; val retry = f.action(); retry.deleteExtractedWav(P)
        check(retry.state.error == null && f.receipt == null && u !in f.db.docs && f.db.deleted == listOf(u,u))
    }
    run("guard_wrong_id_mode") { f ->
        val u = f.create()
        val a = f.action(); a.deleteExtractedWav("not-active")
        val b = f.action(mode=StudioMode.VIDEO); b.deleteExtractedWav(P)
        check(a.state.info == null && b.state.info == null && f.db.deleted.isEmpty() &&
              f.receipt == u.toString() && u in f.db.docs)
    }
    run("read_only_name_and_post_publish") { f ->
        f.db.afterPublish = Read.NULL_CURSOR
        val result = f.save()
        check(result.name == "clip.wav" && !result.reused)
        val u = Uri.parse(checkNotNull(f.receipt))
        f.db.nextRead = Read.THROWS
        check(f.name() == null && f.receipt == u.toString() && u in f.db.docs)
        check(f.name() == "clip.wav" && f.save().reused && f.db.ordinal == 1)
    }
    check(cases == 11 && redDelete == (if (baseline) 3 else 0) && redResave == (if (baseline) 3 else 0))
    println("RESULT mode=" + args[0] + " cases=" + cases + " falseDeletionReports=" + redDelete +
            " duplicatePublications=" + redResave + " allSentinelsIntact=true")
}
