package android.database
interface Cursor : java.io.Closeable {
    fun moveToFirst(): Boolean
    fun getString(index: Int): String?
    fun getInt(index: Int): Int
    fun getLong(index: Int): Long
}
