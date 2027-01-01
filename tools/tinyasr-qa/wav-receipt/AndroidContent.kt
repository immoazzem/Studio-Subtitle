package android.content

import android.database.Cursor
import android.net.Uri
import java.io.OutputStream

// Narrow host substitutes. They implement no behavior; the fixture explicitly supplies observations.
abstract class Context {
    abstract val contentResolver: ContentResolver
    abstract fun getSharedPreferences(name: String, mode: Int): SharedPreferences
    companion object { const val MODE_PRIVATE = 0 }
}
abstract class ContentResolver {
    abstract fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, sort: String?): Cursor?
    abstract fun insert(uri: Uri, values: ContentValues): Uri?
    abstract fun openOutputStream(uri: Uri, mode: String): OutputStream?
    abstract fun update(uri: Uri, values: ContentValues, selection: String?, args: Array<String>?): Int
    abstract fun delete(uri: Uri, selection: String?, args: Array<String>?): Int
}
class ContentValues {
    val entries = mutableMapOf<String,Any>()
    fun put(key: String, value: String) { entries[key] = value }
    fun put(key: String, value: Int) { entries[key] = value }
}
interface SharedPreferences {
    fun getString(key: String, fallback: String?): String?
    fun edit(): Editor
    interface Editor {
        fun putString(key: String, value: String): Editor
        fun remove(key: String): Editor
        fun commit(): Boolean
    }
}
