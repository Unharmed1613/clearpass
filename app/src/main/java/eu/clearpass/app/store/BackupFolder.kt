package eu.clearpass.app.store

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** A folder the user picked, in which the backup copies outlive the app. */
class BackupFolder(private val resolver: ContentResolver, private val treeUri: Uri, private val max: Int = 10) {
    private val folderId = DocumentsContract.getTreeDocumentId(treeUri)

    /** Copies what is missing, keeps the newest [max]. Touches only files that clearpass named itself. Throws [IOException]. */
    suspend fun mirror(copies: List<BackupCopy>) = runInterruptible(Dispatchers.IO) {
        try {
            val there = ownFiles()
            val wanted = copies.map { PREFIX + it.file.name }
            // After the date of the device was ahead, the last state looks like the oldest.
            val last = copies.maxByOrNull { it.file.lastModified() }?.let { PREFIX + it.file.name }
            val keep = (listOfNotNull(last) + (there.keys + wanted).sortedWith(newestFirst)).distinct().take(max).toSet()
            for (copy in copies) {
                val name = PREFIX + copy.file.name
                if (name in keep && name !in there) add(name, copy.file.readBytes())
            }
            // Only now that the new ones are safe.
            for ((name, id) in there) if (name !in keep) DocumentsContract.deleteDocument(resolver, document(id))
        } catch (e: IOException) {
            throw e
        } catch (e: RuntimeException) {
            throw IOException("The folder cannot be used: ${e.javaClass.simpleName}")
        }
    }

    private fun document(id: String) = DocumentsContract.buildDocumentUriUsingTree(treeUri, id)

    private fun ownFiles(): Map<String, String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, folderId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("The folder cannot be read")
        return cursor.use {
            buildMap { while (it.moveToNext()) it.getString(1)?.takeIf(NAME::matches)?.let { name -> put(name, it.getString(0)) } }
        }
    }

    private fun add(name: String, bytes: ByteArray) {
        val uri = DocumentsContract.createDocument(resolver, document(folderId), "application/octet-stream", name) ?: throw IOException("Cannot create a file")
        try {
            (resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write")).use { it.write(bytes) }
        } catch (e: Exception) {
            try {
                DocumentsContract.deleteDocument(resolver, uri)
            } catch (_: Exception) {
                // The folder is gone altogether.
            }
            throw e
        }
    }

    private companion object {
        const val PREFIX = "clearpass-backup-"
        val NAME = Regex(Regex.escape(PREFIX) + """(\d{4}-\d\d-\d\dT\d\d-\d\d-\d\dZ)(?:-(\d+))?\.kdbx""")

        /** Two copies in the same second are numbered. */
        val newestFirst = compareByDescending<String> { NAME.matchEntire(it)?.groupValues?.get(1).orEmpty() }
            .thenByDescending { NAME.matchEntire(it)?.groupValues?.get(2)?.toIntOrNull() ?: 1 }
    }
}
