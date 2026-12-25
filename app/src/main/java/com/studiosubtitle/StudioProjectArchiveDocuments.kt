package com.studiosubtitle

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.UUID

internal object StudioProjectArchiveDocuments {
    /** Create a new file only. Delete only the identified new document after an ordinary failure.
     * A power loss can leave an incomplete external file; its missing checksum prevents restore. */
    fun save(resolver: ContentResolver, tree: Uri, project: PortableSubtitleProject, check: () -> Unit): String {
        val root=DocumentsContract.getTreeDocumentId(tree)
        val children=DocumentsContract.buildChildDocumentsUriUsingTree(tree,root)
        fun list() = resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME),null,null,null)?.use { c ->
            buildMap<String,String> { while(c.moveToNext()) put(c.getString(0),c.getString(1)) }
        } ?: error("Could not list the backup folder. Choose a readable folder.")
        val before = list()
        val stem=project.title.substringBeforeLast('.',project.title).filter { it.isLetterOrDigit() || it in " -_" }
            .trim().take(48).ifBlank { "Studio" }
        val name = "$stem-${UUID.randomUUID()}.ssproject"
        check(before.values.none { it.equals(name,true) }) { "A backup with that name already exists. Try again." }
        check()
        val doc=DocumentsContract.createDocument(resolver,DocumentsContract.buildDocumentUriUsingTree(tree,root),
            "application/octet-stream",name) ?: error("Could not create the new project backup.")
        val id=DocumentsContract.getDocumentId(doc)
        check(doc.authority==tree.authority && doc.scheme==tree.scheme &&
            (!DocumentsContract.isTreeUri(doc) || DocumentsContract.getTreeDocumentId(doc)==root) && id!=root && id !in before &&
            list()[id]==name) { "The provider did not identify a new file. No existing file was opened." }
        var verified=false
        try {
            val expected=MessageDigest.getInstance("SHA-256")
            var count=0
            resolver.openOutputStream(doc,"wt")?.buffered()?.use { destination ->
                val digest=DigestOutputStream(destination,expected)
                val tracked=object: OutputStream() {
                    override fun write(b:Int) { digest.write(b); count++ }
                    override fun write(b:ByteArray,off:Int,len:Int) { digest.write(b,off,len); count+=len }
                    override fun flush()=digest.flush()
                }
                StudioProjectArchive.write(project,tracked,check)
            } ?: error("Could not write the new backup.")
            check()
            verifyPublished(count,expected.digest(),resolver.openInputStream(doc)
                ?: error("The backup could not be read back."),check)
            verified=true
            return name
        } finally { if(!verified) runCatching { DocumentsContract.deleteDocument(resolver,doc) } }
    }
    internal fun verifyPublished(count:Int, expected:ByteArray, input:java.io.InputStream, check:()->Unit) {
        val md=MessageDigest.getInstance("SHA-256")
        var size=0
        input.use { stream ->
            val b=ByteArray(32*1024)
            while(true) { check(); val n=stream.read(b)
                if(n<0) break
                if(n==0 || n>count-size) throw IOException("Saved backup size differs from the project. Backup not verified.")
                md.update(b,0,n); size+=n
            }
        }
        check(size==count && MessageDigest.isEqual(expected,md.digest())) { "The saved backup differs from the project. Backup not verified." }
    }
}
