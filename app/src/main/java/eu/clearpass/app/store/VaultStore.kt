package eu.clearpass.app.store

import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.models.Group
import eu.clearpass.app.merge.MergeNotice
import eu.clearpass.app.merge.MergeResult
import eu.clearpass.app.merge.NoticeKind
import eu.clearpass.app.merge.entriesMissingFrom
import eu.clearpass.app.merge.mergeVaults
import eu.clearpass.app.vault.OpenError
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.VaultException
import eu.clearpass.app.vault.sameCredentials
import eu.clearpass.app.vault.toDraft
import eu.clearpass.app.vault.withCredentials
import eu.clearpass.app.vault.withMasterPassword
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

/** What [VaultStore.moveTo] found. */
enum class FileMatch { SAME, OTHER_VAULT, UNREADABLE, UNREACHABLE }

class FileNotEmptyException : IOException("The file already has content")

/**
 * Opens and saves the vault without ever dropping a change silently. See docs/adr/0003.
 *
 * All calls run one after the other. A vault edited from an older state is merged with what was saved in between.
 */
class VaultStore internal constructor(
    private var file: VaultFile,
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

    /** After [moveTo]: what opens the new file, if not the current master password. */
    private var fileCredentials: Credentials? = null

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
                openLastKnown(pending, credentials, unreadable = !isStillEmpty(bytes))
            } catch (_: VaultException) {
                null
            }
            return@exclusive lastKnown ?: throw e
        }
        if (pending == null || pending.contentEquals(bytes)) {
            restoreVanished(bytes, remote, credentials)?.let { return@exclusive it }
            rememberFile(bytes)
            opened(remote, base = remote, attempt = null)
        } else {
            openWithPending(bytes, remote, pending, credentials)
        }
    }

    /** Without space on the device the vault opens all the same. The older state there stays valid for merging. */
    private fun rememberFile(bytes: ByteArray) {
        try {
            if (!bytes.contentEquals(storage.base)) storage.base = bytes
            storage.pending = null
        } catch (_: IOException) {
            // The next save tells the user if there is still no space.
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
        try {
            storage.pending = restored
            storage.base = bytes
        } catch (_: IOException) {
            // Saving tries it again.
        }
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

    /** Leaves the file alone, for as long as the user has not answered the question about [Vault.unknownElements]. */
    suspend fun keepOnDevice(vault: Vault): SaveResult = exclusive { saveNow(vault, acceptUnknownLoss = true, onlyOnDevice = true) }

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
        vault: Vault, acceptUnknownLoss: Boolean, newCredentials: Credentials? = null, replaceUnreadable: Boolean = false, onlyOnDevice: Boolean = false,
    ): SaveResult {
        val latest = checkNotNull(current) { "Open the vault first" }
        val fileKey = newCredentials ?: fileCredentials
        check(blockedBy == null) { "Recover or discard the waiting changes first" }
        val nothingToSave = vault === latest && fileKey == null && !replaceUnreadable && storage.pending == null && storage.base != null
        if (nothingToSave && !onlyOnDevice) refresh(latest)?.let { return it }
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
        if (onlyOnDevice) return SaveResult.KeptOnDevice(state, KeepReason.UNKNOWN_DATA)

        repeat(MAX_ROUNDS) {
            val remoteBytes = readFile() ?: return SaveResult.KeptOnDevice(state, KeepReason.UNREACHABLE)
            var result = state
            var bytes = myBytes
            var notices = emptyList<MergeNotice>()
            if (!isUnfinishedWrite(remoteBytes)) {
                if (!remoteBytes.contentEquals(storage.base)) {
                    val remote = try {
                        VaultCodec.decode(remoteBytes, fileKey ?: mine.credentials)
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
                        result = (if (fileKey != null) merged.vault.withCredentials(fileKey) else merged.vault).asState()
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

            val saved = result.asState(unknownElements = emptySet())
            confirmed(saved, bytes)
            return SaveResult.Saved(saved, heldNotices.toList()).also {
                heldNotices.clear()
                shownNotices.clear()
            }
        }
        return SaveResult.KeptOnDevice(state, KeepReason.STILL_CHANGING)
    }

    /** The file holds [saved] for sure. */
    private fun confirmed(saved: Vault, bytes: ByteArray) {
        storage.base = bytes
        storage.pending = null
        current = saved
        base = saved
        attempt = null
        leftEmpty = false
        fileCredentials = null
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

    /** After a failed call: clearpass may no longer use the file, so trying again will not help. */
    val fileAccessLost: Boolean get() = file.accessLost

    /** For a new vault. Throws [FileNotEmptyException] and changes nothing if the file already has content. */
    suspend fun create(vault: Vault): SaveResult = exclusive {
        check(current == null && storage.base == null && storage.pending == null) { "There already is a vault" }
        if (readFile()?.isNotEmpty() == true) throw FileNotEmptyException()
        val state = vault.asState()
        current = state
        saveNow(state, acceptUnknownLoss = false)
    }

    /** Puts a backup into a new file, byte for byte. Throws [VaultException], or [FileNotEmptyException] and then changes nothing. */
    suspend fun restore(backup: ByteArray, masterPassword: String): SaveResult = exclusive {
        check(current == null && storage.base == null && storage.pending == null) { "There already is a vault" }
        val state = VaultCodec.decode(backup, VaultCodec.credentials(masterPassword)).asState()
        val there = readFile()
        if (there?.isNotEmpty() == true) throw FileNotEmptyException()
        storage.pending = backup
        current = state
        attempt = backup
        when {
            there == null -> SaveResult.KeptOnDevice(state, KeepReason.UNREACHABLE)
            !write(backup) -> SaveResult.KeptOnDevice(state, KeepReason.WRITE_NOT_CONFIRMED)
            else -> {
                confirmed(state, backup)
                SaveResult.Saved(state, emptyList())
            }
        }
    }

    /** Whether [masterPassword] is the one of the open vault, or else opens the last known state on the device. */
    suspend fun checkPassword(masterPassword: String): Boolean = exclusive {
        val credentials = VaultCodec.credentials(masterPassword)
        current?.let { return@exclusive sameCredentials(it.credentials, credentials) }
        val bytes = storage.pending ?: storage.base ?: return@exclusive false
        try {
            VaultCodec.decode(bytes, credentials)
            true
        } catch (_: VaultException) {
            false
        }
    }

    /**
     * Saves with the old password first. Anything but [SaveResult.Saved] means that the old password still applies on this
     * device. With [KeepReason.WRITE_NOT_CONFIRMED] the file may already have the new one.
     */
    suspend fun changeMasterPassword(vault: Vault, newMasterPassword: String): SaveResult = exclusive {
        var next = vault
        val notices = LinkedHashSet<MergeNotice>()
        fun kept(vault: Vault, reason: KeepReason): SaveResult {
            heldNotices += notices.filter { it !in heldNotices }
            return SaveResult.KeptOnDevice(vault, reason)
        }
        repeat(MAX_ROUNDS) {
            val first = saveNow(next, acceptUnknownLoss = false)
            if (first !is SaveResult.Saved) return@exclusive kept(first.vault, (first as SaveResult.KeptOnDevice).reason)
            next = first.vault
            notices += first.notices

            val changed = next.withMasterPassword(newMasterPassword, clock.instant()).asState()
            val bytes = VaultCodec.encode(changed)
            val remoteBytes = readFile() ?: return@exclusive kept(next, KeepReason.UNREACHABLE)
            if (!remoteBytes.contentEquals(storage.base)) return@repeat

            // Until the new password is confirmed, the old one opens everything on the device.
            storage.pending = remoteBytes
            backUp(remoteBytes)
            attempt = bytes
            if (!write(bytes)) return@exclusive kept(next, KeepReason.WRITE_NOT_CONFIRMED)
            confirmed(changed, bytes)
            return@exclusive SaveResult.Saved(changed, notices.toList())
        }
        kept(next, KeepReason.STILL_CHANGING)
    }

    /**
     * Continues with [candidate] if it holds the same vault. Its content is merged by the next save.
     * [filePassword] only if it differs from the current one. It applies from that save on.
     */
    suspend fun moveTo(candidate: VaultFile, filePassword: String? = null): FileMatch = exclusive {
        val mine = checkNotNull(current) { "Open the vault first" }
        check(blockedBy == null) { "Recover or discard the waiting changes first" }
        val credentials = filePassword?.let(VaultCodec::credentials)
        val theirs = try {
            VaultCodec.decode(candidate.read(), credentials ?: mine.credentials)
        } catch (_: IOException) {
            return@exclusive FileMatch.UNREACHABLE
        } catch (_: VaultException) {
            return@exclusive FileMatch.UNREADABLE
        }
        if (theirs.root.uuid != mine.root.uuid && !theirs.sharesEntryWith(mine)) return@exclusive FileMatch.OTHER_VAULT
        file = candidate
        fileCredentials = credentials
        attempt = null
        leftEmpty = false
        FileMatch.SAME
    }

    private fun Vault.sharesEntryWith(other: Vault): Boolean {
        fun Group.any(): Boolean = entries.any { other.entry(it.uuid) != null } || groups.any { it.any() }
        return root.any()
    }

    /** Forgets everything that is readable. Waits for a running save. Afterwards [open] is needed again. */
    suspend fun close() = exclusive {
        current = null
        base = null
        blockedBy = null
        fileCredentials = null
        attempt = null
        leftEmpty = false
        heldNotices.clear()
        shownNotices.clear()
    }

    /** Not cancelled halfway, so that a closing screen does not leave half a file behind. */
    private suspend fun <T> exclusive(block: suspend () -> T): T = mutex.withLock { withContext(NonCancellable + io) { block() } }

    private suspend fun readFile(): ByteArray? = try {
        file.read()
    } catch (_: IOException) {
        null
    }

    /** Reads the file again without having anything to save. Null if saved versions are missing in it, then they have to be merged back in. */
    private suspend fun refresh(latest: Vault): SaveResult? {
        val bytes = readFile() ?: return SaveResult.KeptOnDevice(latest, KeepReason.UNREACHABLE)
        val known = storage.base
        if (bytes.contentEquals(known)) return SaveResult.Saved(latest, heldNotices.toList()).also { heldNotices.clear() }
        val remote = try {
            VaultCodec.decode(bytes, latest.credentials)
        } catch (e: VaultException) {
            return SaveResult.KeptOnDevice(latest, if (e.error == OpenError.WrongPasswordOrDamaged) KeepReason.REMOTE_PASSWORD_CHANGED else KeepReason.REMOTE_DAMAGED)
        }
        if (remote.root.uuid != latest.root.uuid || remote.entriesMissingFrom(latest).isNotEmpty()) return null
        rememberFile(bytes)
        current = remote
        base = remote
        return SaveResult.Saved(remote, heldNotices.toList()).also { heldNotices.clear() }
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
    private fun isUnfinishedWrite(remote: ByteArray): Boolean = remote.isPartOf(attempt) || (remote.isEmpty() && leftEmpty) || isStillEmpty(remote)

    /** A new vault that never reached its file. */
    private fun isStillEmpty(remote: ByteArray): Boolean = remote.isEmpty() && storage.base == null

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

    private companion object {
        const val MAX_ROUNDS = 3
        const val MIN_PART_SIZE = 256
    }
}
