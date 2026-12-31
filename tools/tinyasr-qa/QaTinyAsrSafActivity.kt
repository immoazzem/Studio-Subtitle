package com.studiosubtitle

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract

/** Disposable debug overlay only. It launches the real Android system picker;
 * no test provider, forged URI result, direct file permission, or broad storage permission. */
class QaTinyAsrSafActivity : Activity() {
    companion object {
        const val folderId = "primary:Download/StudioTinyASRQA"
        private const val request = 7314
        @Volatile var granted: Uri? = null
            private set
        @Volatile var failure: String? = null
            private set
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            granted = null
            failure = null
        }
    }

    fun openTree() {
        val initial = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", folderId)
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, initial)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION)
        startActivityForResult(intent, request)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != request) return
        try {
            check(resultCode == RESULT_OK && data != null) { "System document tree selection was cancelled" }
            val uri = requireNotNull(data.data)
            check(uri.authority == "com.android.externalstorage.documents" && DocumentsContract.isTreeUri(uri))
            check(DocumentsContract.getTreeDocumentId(uri) == folderId) { "Unexpected folder selected" }
            val readWrite = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            check(data.flags and readWrite == readWrite) { "Picker did not grant read/write permission" }
            contentResolver.takePersistableUriPermission(uri, data.flags and readWrite)
            check(contentResolver.persistedUriPermissions.any {
                it.uri == uri && it.isReadPermission && it.isWritePermission
            }) { "Real tree persistable permission not confirmed" }
            granted = uri
        } catch (e: Exception) {
            failure = e.message ?: e.javaClass.simpleName
        }
    }
}
