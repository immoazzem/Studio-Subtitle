package android.provider
import android.net.Uri
object MediaStore {
    const val VOLUME_EXTERNAL_PRIMARY = "external_primary"
    object MediaColumns {
        const val DISPLAY_NAME = "_display_name"
        const val IS_PENDING = "is_pending"
        const val SIZE = "_size"
        const val MIME_TYPE = "mime_type"
        const val RELATIVE_PATH = "relative_path"
    }
    object Audio { object Media {
        fun getContentUri(volume: String) = Uri.parse("content://media/" + volume + "/audio/media")
    } }
}
