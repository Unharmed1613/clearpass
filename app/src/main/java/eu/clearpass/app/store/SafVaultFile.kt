package eu.clearpass.app.store

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import java.io.FileNotFoundException
import java.io.IOException
import java.io.SyncFailedException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/** A vault file that belongs to another app, usually that of a cloud provider. Reached through Android's file picker. */
class SafVaultFile(
    private val resolver: ContentResolver, val uri: Uri, private val timeoutMillis: Long = 30_000,
    private val isGranted: () -> Boolean = { resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission && it.isWritePermission } },
) : VaultFile {
    @Volatile override var accessLost = false
        private set

    override suspend fun read(): ByteArray = access { attempt ->
        val input = resolver.openInputStream(uri, attempt) ?: throw IOException("No content")
        input.use { it.readBytes() }
    }

    override suspend fun write(bytes: ByteArray) = access { attempt ->
        val descriptor = open("rwt", attempt) ?: open("wt", attempt) ?: throw IOException("Cannot be opened for writing")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { out ->
            attempt.check()
            out.write(bytes)
            out.flush()
            try {
                out.fd.sync()
            } catch (_: SyncFailedException) {
                // Pipes cannot do that. VaultStore reads the file again anyway.
            }
        }
    }

    /** Null if the provider does not know [mode]. */
    private fun open(mode: String, attempt: Attempt): ParcelFileDescriptor? {
        attempt.check()
        return try {
            resolver.openFileDescriptor(uri, mode, attempt.signal)
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: UnsupportedOperationException) {
            null
        } catch (e: FileNotFoundException) {
            if (mode == "wt") throw e else null
        }
    }

    private fun ContentResolver.openInputStream(uri: Uri, attempt: Attempt) =
        openFileDescriptor(uri, "r", attempt.signal)?.let { ParcelFileDescriptor.AutoCloseInputStream(it) }

    private class Attempt {
        val signal = CancellationSignal()
        private val over = AtomicBoolean()

        fun giveUp() {
            over.set(true)
            signal.cancel()
        }

        fun check() {
            if (over.get()) throw IOException("Given up")
        }
    }

    /** Other apps can hang for any time and do not have to react to a cancellation. So they get a thread that can be left behind. */
    private suspend fun <T : Any> access(block: (Attempt) -> T): T {
        val attempt = Attempt()
        val done = CompletableDeferred<Result<T>>()
        thread(isDaemon = true, name = "vault-file") { done.complete(runCatching { block(attempt) }.onFailure { noteFailure(it, attempt) }) }
        val result = withTimeoutOrNull(timeoutMillis) { done.await() }
        if (result == null) {
            attempt.giveUp()
            accessLost = false
            throw IOException("The provider does not answer")
        }
        // The original error can name the file, so it is not passed on.
        return result.getOrElse { throw IOException("The provider failed: ${it.javaClass.simpleName}") }.also { accessLost = false }
    }

    private fun noteFailure(error: Throwable, attempt: Attempt) {
        val lost = error is SecurityException || !isGranted() || (error is FileNotFoundException && !isKnown(attempt))
        if (!attempt.signal.isCanceled) accessLost = lost
    }

    /** Cloud apps report "not found" while offline, too. Then they usually still list the file. */
    private fun isKnown(attempt: Attempt): Boolean = try {
        resolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID), null, null, null, attempt.signal)?.use { it.count > 0 } == true
    } catch (_: Exception) {
        false
    }

    companion object {
        private const val READ_WRITE = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

        /** Keeps the access beyond a restart. False if the provider grants reading only, or nothing lasting. */
        fun keepAccess(resolver: ContentResolver, uri: Uri): Boolean = try {
            resolver.takePersistableUriPermission(uri, READ_WRITE)
            true
        } catch (_: SecurityException) {
            false
        }

        fun releaseAccess(resolver: ContentResolver, uri: Uri) {
            try {
                resolver.releasePersistableUriPermission(uri, READ_WRITE)
            } catch (_: SecurityException) {
                // Already gone.
            }
        }
    }
}
