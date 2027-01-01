package eu.clearpass.app.backup

import eu.clearpass.app.settings.SettingsStore
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.VaultStorage
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** An encrypted vault file and when it was made. */
class VaultCopy(val bytes: ByteArray, val savedAt: Instant)

/**
 * The one file that Android's own backup may take, see `backup_rules.xml`: an encrypted copy of the vault in [dir].
 * It exists only while the user wants that backup, or after Android brought it back and until there is a vault again. Then it
 * moves to the backup copies on the device: it may be another vault, and the last copy of it.
 */
class GoogleBackup(private val dir: File, private val settings: SettingsStore, private val clock: Clock, private val copies: (VaultLocation) -> VaultStorage) {
    private val storage = VaultStorage(dir)

    /** Brings the copy in line with the vault and the setting. Throws [IOException] if the device is full. */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        val now = settings.data.first()
        val location = now.location ?: return@withContext
        if (!now.googleBackup) {
            val there = storage.base ?: return@withContext
            if (!there.contentEquals(copies(location).base)) copies(location).addBackup(there, clock.instant())
            return@withContext delete()
        }
        val bytes = copies(location).base ?: return@withContext
        if (storage.base?.contentEquals(bytes) != true) storage.base = bytes
    }

    fun delete() {
        dir.deleteRecursively()
    }

    suspend fun read(): VaultCopy? = withContext(Dispatchers.IO) {
        try {
            storage.base?.let { VaultCopy(it, Instant.ofEpochMilli(File(dir, NAME).lastModified())) }
        } catch (_: IOException) {
            null
        }
    }

    companion object {
        /** As [VaultStorage] calls its base. */
        private const val NAME = "base.kdbx"
        const val FOLDER = "google-backup"
    }
}
