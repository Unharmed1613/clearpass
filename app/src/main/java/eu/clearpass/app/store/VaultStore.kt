package eu.clearpass.app.store

import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import eu.clearpass.app.merge.MergeNotice
import eu.clearpass.app.merge.MergeResult
import eu.clearpass.app.merge.NoticeKind
import eu.clearpass.app.merge.entriesMissingFrom
import eu.clearpass.app.merge.mergeVaults
import eu.clearpass.app.vault.OpenError
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.VaultException
import eu.clearpass.app.vault.toDraft
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why changes are only on the device so far. */
enum class KeepReason {
    UNREACHABLE,

    /** The file does not open with the master password of the vault. It may also be damaged, the format does not tell. */
    REMOTE_PASSWORD_CHANGED,
    REMOTE_DAMAGED,
    WRITE_NOT_CONFIRMED,
    MERGE_FAILED,
    STILL_CHANGING,

    /** Saving would drop data that clearpass does not know. Needs the user's consent. */
    UNKNOWN_DATA,
}

sealed interface SaveResult {
    /** Continue with this vault: it can contain changes from the other side. */
    val vault: Vault

    data class Saved(override val vault: Vault, val notices: List<MergeNotice>) : SaveResult

    /**
     * The changes are safe on the device and are picked up by the next save or [VaultStore.open]. Exceptions: with
     * [KeepReason.UNKNOWN_DATA] they may exist in [vault] alone, with [KeepReason.MERGE_FAILED] in a backup copy.
     */
    data class KeptOnDevice(override val vault: Vault, val reason: KeepReason) : SaveResult
}

data class Opened(
    val vault: Vault,
    val notices: List<MergeNotice>,
    /** The file could not be reached or read, this is the last known state. */
    val offline: Boolean,
    /**
     * The file was there, but did not open. It is damaged, or its master password was changed and the old one was entered.
     * See [VaultStore.replaceUnreadableFile].
     */
    val fileUnreadable: Boolean,
    /** There are changes that are not in the file yet. */
    val needsSave: Boolean,
    /**
     * Changes from before the master password was changed are waiting. Ask for the old password and call
     * [VaultStore.recoverPending], or [VaultStore.discardPending]. Saving is refused until then.
     */
    val pendingNeedsOldPassword: Boolean,
)

/**
 * Opens and saves the vault without ever dropping a change silently. See docs/adr/0003.
 *
 * All calls run one after the other. A vault edited from an older state is merged with what was saved in between.
 */
class VaultStore internal constructor(
    private val file: VaultFile,
    private val storage: VaultStorage,
    private val clock: Clock,
    private val io: CoroutineDispatcher,
    private val merge: (local: Vault, remote: Vault, base: Vault?) -> MergeResult,
) {
    constructor(file: VaultFile, storage: VaultStorage, clock: Clock, io: CoroutineDispatcher = Dispatchers.IO) :
        this(file, storage, clock, io, ::mergeVaults)

    private val mutex = Mutex()

    /** The latest state that was opened or saved. Null until the vault is open. */
    private var current: Vault? = null

    /** [VaultStorage.base], opened. Null if not needed so far or not readable. */
    private var base: Vault? = null

    /** The file as it was when opened. Only set while changes wait for the old master password. */
    private var blockedBy: ByteArray? = null

    /** What clearpass last wrote or was about to write, until confirmed. Recognizes a file that is a part of it. */
    private var attempt: ByteArray? = null

    /** The file was empty right after clearpass wrote to it. */
    private var leftEmpty = false

    /** The last file that was backed up, so that repeated attempts do not push out older copies. */
    private var backedUp: ByteArray? = null

    private val shownNotices = mutableSetOf<MergeNotice>()
    private val heldNotices = mutableListOf<MergeNotice>()

    /** Throws [VaultException], or [IOException] if neither the file nor a known state can be read. */
    suspend fun open(masterPassword: String): Opened = exclusive {
        val credentials = VaultCodec.credentials(masterPassword)
        val pending = storage.pending
        val bytes = try {
            file.read()
        } catch (e: IOException) {
            return@exclusive openLastKnown(pending, credentials, unreadable = false) ?: throw e
        }
        val remote = try {
            VaultCodec.decode(bytes, credentials)
        } catch (e: VaultException) {
            // The password still opens what is on the device, so it is not simply mistyped.
            val lastKnown = try {
                openLastKnown(pending, credentials, unreadable = true)
            } catch (_: VaultException) {
                null
            }
            return@exclusive lastKnown ?: throw e
        }
        if (pending == null || pending.contentEquals(bytes)) {
            restoreVanished(bytes, remote, credentials)?.let { return@exclusive it }
            storage.base = bytes
            storage.pending = null
            opened(remote, base = remote, attempt = null)
        } else {
            openWithPending(bytes, remote, pending, credentials)
        }
    }

    /** Brings back what was already saved, if the cloud folder went back to an older file. Null if nothing is missing. */
    private fun restoreVanished(bytes: ByteArray, remote: Vault, credentials: Credentials): Opened? {
        val lastBytes = storage.base ?: return null
        if (lastBytes.contentEquals(bytes) || bytes.contentEquals(storage.pending)) return null
        val last = readBase(credentials)
        if (last == null) {
            storage.addBackup(lastBytes, clock.instant())
            return null
        }
        val missing = remote.entriesMissingFrom(last)
        if (missing.isEmpty()) return null
        storage.addBackup(lastBytes, clock.instant())
        val merged = tryMerge(last, remote, last) ?: return null
        val notices = merged.notices + missing.map { id ->
            MergeNotice(NoticeKind.RESTORED_FROM_DEVICE, id, merged.vault.entry(id)?.toDraft()?.title.orEmpty())
        }
        // From here on it is a change like any other that has not reached the file.
        val restored = VaultCodec.encode(merged.vault)
        storage.pending = restored
        storage.base = bytes
        return opened(merged.vault, base = remote, attempt = restored, needsSave = true, notices = notices)
    }

    private fun openLastKnown(pending: ByteArray?, credentials: Credentials, unreadable: Boolean): Opened? {
        val bytes = pending ?: storage.base ?: return null
        val vault = VaultCodec.decode(bytes, credentials)
        return opened(vault, base = if (pending == null) vault else null, attempt = pending, offline = true, unreadable = unreadable, needsSave = pending != null)
    }

    /** Leaves base and pending as they are until a save is confirmed. After a crash the same merge happens again. */
    private fun openWithPending(bytes: ByteArray, remote: Vault, pending: ByteArray, credentials: Credentials): Opened {
        val mine = try {
            VaultCodec.decode(pending, credentials)
        } catch (_: VaultException) {
            return opened(remote, base = null, attempt = null, blockedBy = bytes)
        }
        val base = readBase(credentials)
        val merged = tryMerge(mine, remote, base) ?: MergeResult(mine, emptyList())
        return opened(merged.vault, base, attempt = pending, needsSave = true, notices = merged.notices)
    }

    private fun opened(
        vault: Vault, base: Vault?, attempt: ByteArray?, offline: Boolean = false, needsSave: Boolean = false,
        notices: List<MergeNotice> = emptyList(), blockedBy: ByteArray? = null, unreadable: Boolean = false,
    ): Opened {
        val state = vault.asState()
        current = state
        this.base = base
        this.attempt = attempt
        this.blockedBy = blockedBy
        leftEmpty = false
        heldNotices.clear()
        shownNotices.clear()
        shownNotices += notices
        return Opened(state, notices, offline, unreadable, needsSave, pendingNeedsOldPassword = blockedBy != null)
    }

    /**
     * Saves on the device first, then to the file. Throws [IOException] only if even the device cannot store it.
     * [acceptUnknownLoss] is the user's consent to drop [Vault.unknownElements].
     */
    suspend fun save(vault: Vault, acceptUnknownLoss: Boolean = false): SaveResult = exclusive { saveNow(vault, acceptUnknownLoss) }

    /**
     * Like [save], but overwrites the file if it does not open. Only after the user agreed: changes made elsewhere may be in
     * it. It is kept as a backup copy.
     */
    suspend fun replaceUnreadableFile(vault: Vault, acceptUnknownLoss: Boolean = false): SaveResult =
        exclusive { saveNow(vault, acceptUnknownLoss, replaceUnreadable = true) }

    /** For [KeepReason.REMOTE_PASSWORD_CHANGED]: opens the file with [newMasterPassword], which applies from then on. */
    suspend fun saveWithNewPassword(vault: Vault, newMasterPassword: String, acceptUnknownLoss: Boolean = false): SaveResult =
        exclusive { saveNow(vault, acceptUnknownLoss, newCredentials = VaultCodec.credentials(newMasterPassword)) }

    private suspend fun saveNow(
        vault: Vault, acceptUnknownLoss: Boolean, newCredentials: Credentials? = null, replaceUnreadable: Boolean = false,
    ): SaveResult {
        val latest = checkNotNull(current) { "Open the vault first" }
        check(blockedBy == null) { "Recover or discard the waiting changes first" }
        if (vault.unknownElements.isNotEmpty() && !acceptUnknownLoss) return SaveResult.KeptOnDevice(vault, KeepReason.UNKNOWN_DATA)

        // Something else was saved since this vault was opened, for example by autofill.
        val mine = if (vault.state === latest) vault else {
            val combined = tryMerge(vault, latest, vault.state)
            if (combined == null) {
                storage.addBackup(VaultCodec.encode(vault), clock.instant())
                return SaveResult.KeptOnDevice(vault, KeepReason.MERGE_FAILED)
            }
            hold(combined.notices)
            combined.vault
        }
        val myBytes = VaultCodec.encode(mine)
        storage.pending = myBytes
        val state = mine.asState()
        current = state

        repeat(MAX_ROUNDS) {
            val remoteBytes = readFile() ?: return SaveResult.KeptOnDevice(state, KeepReason.UNREACHABLE)
            var result = state
            var bytes = myBytes
            var notices = emptyList<MergeNotice>()
            if (!isUnfinishedWrite(remoteBytes)) {
                if (!remoteBytes.contentEquals(storage.base)) {
                    val remote = try {
                        VaultCodec.decode(remoteBytes, newCredentials ?: mine.credentials)
                    } catch (e: VaultException) {
                        val wrongPassword = e.error == OpenError.WrongPasswordOrDamaged
                        if (!replaceUnreadable) {
                            return SaveResult.KeptOnDevice(state, if (wrongPassword) KeepReason.REMOTE_PASSWORD_CHANGED else KeepReason.REMOTE_DAMAGED)
                        }
                        null
                    }
                    // Consent covers only what the user was told about.
                    if (remote != null && (remote.unknownElements - mine.unknownElements).isNotEmpty()) {
                        val informed = mine.asState(mine.unknownElements + remote.unknownElements)
                        current = informed
                        return SaveResult.KeptOnDevice(informed, KeepReason.UNKNOWN_DATA)
                    }
                    if (remote != null) {
                        if (!remoteBytes.contentEquals(backedUp)) storage.addBackup(myBytes, clock.instant())
                        val merged = tryMerge(mine, remote, base ?: readBase(mine.credentials).also { base = it })
                        if (merged == null) {
                            backUp(remoteBytes)
                            return SaveResult.KeptOnDevice(state, KeepReason.MERGE_FAILED)
                        }
                        result = (if (newCredentials != null) merged.vault.withCredentials(newCredentials) else merged.vault).asState()
                        bytes = VaultCodec.encode(result)
                        notices = merged.notices
                    }
                }
                if (remoteBytes.isNotEmpty()) backUp(remoteBytes)
            }
            val again = readFile() ?: return SaveResult.KeptOnDevice(state, KeepReason.UNREACHABLE)
            if (!again.contentEquals(remoteBytes)) return@repeat

            storage.pending = bytes
            current = result
            attempt = bytes
            hold(notices)
            if (!write(bytes)) return SaveResult.KeptOnDevice(result, KeepReason.WRITE_NOT_CONFIRMED)

            storage.base = bytes
            storage.pending = null
            val saved = result.asState(unknownElements = emptySet())
            current = saved
            base = saved
            attempt = null
            leftEmpty = false
            return SaveResult.Saved(saved, heldNotices.toList()).also {
                heldNotices.clear()
                shownNotices.clear()
            }
        }
        return SaveResult.KeptOnDevice(state, KeepReason.STILL_CHANGING)
    }

    /** After [Opened.pendingNeedsOldPassword]. Throws [VaultException] if [oldMasterPassword] does not fit either. */
    suspend fun recoverPending(vault: Vault, oldMasterPassword: String): Opened = exclusive {
        checkNotNull(blockedBy) { "Nothing to recover" }
        val old = VaultCodec.credentials(oldMasterPassword)
        val pending = checkNotNull(storage.pending)
        val mine = VaultCodec.decode(pending, old)
        val base = readBase(old)
        val merged = merge(mine, vault, base)
        opened(merged.vault.withCredentials(vault.credentials), base, attempt = pending, needsSave = true, notices = merged.notices)
    }

    /** After [Opened.pendingNeedsOldPassword]: gives up the waiting changes. They stay available as a backup copy. */
    suspend fun discardPending() = exclusive {
        val bytes = checkNotNull(blockedBy) { "Nothing to discard" }
        storage.pending?.let { storage.addBackup(it, clock.instant()) }
        storage.base = bytes
        storage.pending = null
        base = current
        blockedBy = null
    }

    /** Not cancelled halfway, so that a closing screen does not leave half a file behind. */
    private suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { withContext(NonCancellable + io) { block() } }

    private suspend fun readFile(): ByteArray? = try {
        file.read()
    } catch (_: IOException) {
        null
    }

    /** Whether the file really has the new content afterwards. */
    private suspend fun write(bytes: ByteArray): Boolean {
        val written = try {
            file.write(bytes)
            true
        } catch (_: IOException) {
            false // It may have emptied the file already.
        }
        val after = readFile()
        leftEmpty = after?.isEmpty() == true
        return written && after.contentEquals(bytes)
    }

    private fun backUp(remoteBytes: ByteArray) {
        if (remoteBytes.contentEquals(backedUp)) return
        storage.addBackup(remoteBytes, clock.instant())
        backedUp = remoteBytes
    }

    /** An empty file counts only if it was empty right after our own write, because a cloud app can deliver one, too. */
    private fun isUnfinishedWrite(remote: ByteArray): Boolean = remote.isPartOf(attempt) || (remote.isEmpty() && leftEmpty)

    /** The first bytes are alike in all vault files, so very short ones prove nothing. */
    private fun ByteArray.isPartOf(whole: ByteArray?): Boolean =
        whole != null && size in MIN_PART_SIZE until whole.size && indices.all { this[it] == whole[it] }

    private fun readBase(credentials: Credentials): Vault? = storage.base?.let {
        try {
            VaultCodec.decode(it, credentials)
        } catch (_: VaultException) {
            null
        }
    }

    /** Null if merging fails. That would be a bug, but one that must not cost any data. */
    private fun tryMerge(local: Vault, remote: Vault, base: Vault?): MergeResult? = try {
        merge(local, remote, base)
    } catch (_: Exception) {
        null
    }

    /**
     * Remembers notices for the next successful save. A deletion that the user was told about when opening shows up again
     * then. An edit on both sides does not, so if there is one, it is new.
     */
    private fun hold(notices: List<MergeNotice>) {
        heldNotices += notices.filter { it !in heldNotices && (it.kind == NoticeKind.EDITED_ON_BOTH || it !in shownNotices) }
    }

    private fun Vault.withCredentials(credentials: Credentials): Vault = with(
        when (val db = db) {
            is KeePassDatabase.Ver3x -> db.copy(credentials = credentials)
            is KeePassDatabase.Ver4x -> db.copy(credentials = credentials)
        },
    )

    private companion object {
        const val MAX_ROUNDS = 3
        const val MIN_PART_SIZE = 256
    }
}
