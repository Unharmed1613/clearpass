package eu.clearpass.app.session

import eu.clearpass.app.merge.MergeNotice
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.store.VaultFile
import eu.clearpass.app.store.VaultStore
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.OpenError
import eu.clearpass.app.vault.Vault
import java.util.UUID

/** Where the changes of the user are. */
sealed interface SyncState {
    data object InFile : SyncState
    data object Saving : SyncState

    /** Opened from the copy on the device, nothing is waiting. */
    data class FromDevice(val accessLost: Boolean, val fileUnreadable: Boolean) : SyncState
    data class Waiting(val reason: KeepReason, val accessLost: Boolean) : SyncState

    /** Not even the device could store the changes, usually because it is full. They are lost when locking. */
    data object NotStored : SyncState
}

sealed interface SessionState {
    data object Loading : SessionState
    data object NoVault : SessionState
    data class Locked(val vaultName: String) : SessionState
    data class Open(
        val vault: Vault, val vaultName: String, val sync: SyncState, val notices: List<MergeNotice>, val needsOldPassword: Boolean,
        val draftWasSaved: Boolean,
    ) : SessionState {
        /** Vault data must not show up in a log. */
        override fun toString() = "Open($sync)"
    }
}

sealed interface UnlockResult {
    data object Ok : UnlockResult
    data class Failed(val error: OpenError) : UnlockResult
    data class Unreachable(val accessLost: Boolean) : UnlockResult

    /** A new vault only goes into an empty file. */
    data object FileNotEmpty : UnlockResult

    /** The device is full, so clearpass cannot remember the file. */
    data object NotStored : UnlockResult
}

/** The vault was locked before the call got its turn. Nothing happened. */
class LockedException : IllegalStateException("The vault is locked")

/** Changes wait for the old master password. Recover or discard them first. Nothing happened. */
class OldPasswordFirstException : IllegalStateException("Recover or discard the waiting changes first")

/**
 * [entryId] null: a new entry in [folderId]. [original] tells whether anything changed.
 * [kept] is the draft as it already is in the vault since the user left the app, for a new entry as [keptId].
 */
data class EntryEditor(
    val entryId: UUID?, val folderId: UUID, val original: EntryDraft, val draft: EntryDraft, val kept: EntryDraft = original, val keptId: UUID? = entryId,
)

/** Everything the session needs to know about where vaults are. */
interface VaultPlaces {
    /** Called once for each location that is used. */
    fun store(location: VaultLocation): VaultStore
    fun file(location: VaultLocation): VaultFile

    /** Deletes what clearpass keeps on the device. Never touches the vault file. */
    fun deleteCopies(location: VaultLocation)

    /** The user gives up the vault: nothing of it may be backed up any longer, and no other vault to the same place. Throws [IOException]. */
    suspend fun endBackups()

    /** Gives back the lasting access to the file. */
    fun release(uri: String)
}
