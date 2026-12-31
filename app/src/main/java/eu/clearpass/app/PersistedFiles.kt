package eu.clearpass.app

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.SafVaultFile
import eu.clearpass.app.ui.PickedFiles
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps access to picked files after a restart. */
class PersistedFiles(private val resolver: ContentResolver) : PickedFiles {
    override suspend fun vault(uri: Uri): VaultLocation? = withContext(Dispatchers.IO) {
        val had = resolver.persistedUriPermissions.any { it.uri == uri }
        if (!folder(uri)) return@withContext null
        var name = "clearpass.kdbx"
        var writable = true
        try {
            resolver.query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_FLAGS), null, null, null)?.use {
                if (it.moveToFirst()) {
                    it.getString(0)?.let { given -> name = given }
                    writable = it.isNull(1) || it.getInt(1) and Document.FLAG_SUPPORTS_WRITE != 0
                }
            }
        } catch (_: RuntimeException) {
            // The app that owns the file does not answer properly. Reading and writing will tell.
        }
        if (writable) return@withContext VaultLocation(uri.toString(), name, UUID.randomUUID().toString())
        if (!had) release(uri.toString())
        null
    }

    override fun folder(uri: Uri): Boolean = SafVaultFile.keepAccess(resolver, uri)

    override suspend fun read(uri: Uri): ByteArray? {
        val size = withContext(Dispatchers.IO) {
            try {
                resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
            } catch (_: RuntimeException) {
                null
            }
        }
        if (size != null && size > MOST_BYTES) return null
        return try {
            SafVaultFile(resolver, uri).read()
        } catch (_: IOException) {
            null
        }
    }

    override fun release(uri: String) = SafVaultFile.releaseAccess(resolver, Uri.parse(uri))

    private companion object {
        const val MOST_BYTES = 50_000_000L
    }
}
