package eu.clearpass.app.session

import eu.clearpass.app.merge.MergeNotice
import eu.clearpass.app.settings.SettingsStore
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.store.FileMatch
import eu.clearpass.app.store.FileNotEmptyException
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.store.Opened
import eu.clearpass.app.store.SaveResult
import eu.clearpass.app.store.VaultStore
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.KdfTuning
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.VaultException
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.editEntry
import eu.clearpass.app.vault.toDraft
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Holds the open vault and is the only one to use [VaultStore]. Edits are visible at once and saved in the background.
 * All calls on the thread of [scope]; the slow work happens elsewhere.
 */
class VaultSession(
    private val scope: CoroutineScope, private val settings: SettingsStore, private val clock: Clock, private val bootCount: Int,
    private val places: VaultPlaces,
) {
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private val _editor = MutableStateFlow<EntryEditor?>(null)
    val editor: StateFlow<EntryEditor?> = _editor.asStateFlow()

    /** For everything that opens, closes or replaces the vault. */
    private val mutex = Mutex()
    private var store: VaultStore? = null
    private var vaultName = ""

    private var saving: Job? = null
    private var closing: Job? = null
    private var saveAgain = false
    private var replaceUnreadable = false

    /** The vault that needs no further attempt to save. Anything else in [state] still has to go to the store. */
    private var settled: Vault? = null

    /** The user agreed to lose what clearpass does not know. Until locking. */
    private var lossAccepted = false

    /** What to go back to if the user does not agree. Only set if nothing but the question itself is open. */
    private var syncBeforeQuestion: SyncState? = null

    private var opening = false
    private var lockAfterOpening = false

    // What the user should hear about after the next unlock.
    private var laterNotices = emptyList<MergeNotice>()
    private var draftWasSaved = false

    init {
        scope.launch {
            val location = settings.data.first().location
            if (_state.value == SessionState.Loading) {
                vaultName = location?.name.orEmpty()
                _state.value = if (location == null) SessionState.NoVault else SessionState.Locked(location.name)
            }
        }
    }

    // Opening

    suspend fun create(location: VaultLocation, masterPassword: String, rounds: Long): UnlockResult = add(location) { store ->
        val vault = VaultCodec.create(location.name.removeSuffix(".kdbx"), VaultCodec.credentials(masterPassword), KdfTuning.newParameters(rounds))
        val result = store.create(vault)
        settled = result.vault
        show(result.vault, syncAfter(result, store), emptyList())
    }

    /** Like [create], with the content of a backup. */
    suspend fun restore(location: VaultLocation, backup: ByteArray, masterPassword: String): UnlockResult = add(location) { store ->
        val result = store.restore(backup, masterPassword)
        settled = result.vault
        show(result.vault, syncAfter(result, store), emptyList())
    }

    /** Stores the location only after success. */
    suspend fun connect(location: VaultLocation, masterPassword: String): UnlockResult = add(location) { store -> show(store.open(masterPassword), store) }

    private suspend fun add(location: VaultLocation, open: suspend (VaultStore) -> Unit): UnlockResult = whileOpening {
        // Asked twice, for example after the screen was rebuilt meanwhile.
        if (_state.value is SessionState.Open || settings.data.first().location != null) return@whileOpening UnlockResult.Ok
        val store = places.store(location)
        val before = _state.value
        vaultName = location.name
        var result = attempt(store) { open(store) }
        if (result == UnlockResult.Ok) {
            val remembered = settings.tryUpdate {
                it.copy(location = location, lastPasswordUnlock = clock.instant(), lastPasswordBoot = bootCount, sealedPassword = null, fasterUnlockDeclined = false)
            }
            if (!remembered) result = UnlockResult.NotStored
        }
        if (result == UnlockResult.Ok) {
            this.store = store
        } else {
            saveAgain = false
            saving?.join()
            store.close()
            settled = null
            _state.value = before
            places.deleteCopies(location)
        }
        result
    }

    suspend fun unlock(masterPassword: String, byFingerprint: Boolean = false): UnlockResult = whileOpening {
        if (_state.value !is SessionState.Locked) return@whileOpening UnlockResult.Ok
        val store = store ?: places.store(checkNotNull(settings.data.first().location)).also { store = it }
        attempt(store) { show(store.open(masterPassword), store) }.also { result ->
            if (result == UnlockResult.Ok && !byFingerprint) {
                settings.tryUpdate { it.copy(lastPasswordUnlock = clock.instant(), lastPasswordBoot = bootCount) }
            }
        }
    }

    /** Runs to the end even if the screen that asked is gone. */
    private suspend fun whileOpening(block: suspend () -> UnlockResult): UnlockResult = withContext(NonCancellable) {
        closing?.join()
        mutex.withLock {
            opening = true
            try {
                block()
            } finally {
                opening = false
                if (lockAfterOpening) {
                    lockAfterOpening = false
                    lock()
                }
            }
        }
    }

    private suspend fun attempt(store: VaultStore, open: suspend () -> Unit): UnlockResult = try {
        open()
        UnlockResult.Ok
    } catch (e: VaultException) {
        UnlockResult.Failed(e.error)
    } catch (_: FileNotEmptyException) {
        UnlockResult.FileNotEmpty
    } catch (_: IOException) {
        UnlockResult.Unreachable(store.fileAccessLost)
    }

    private fun show(opened: Opened, store: VaultStore) {
        val sync = when {
            opened.needsSave -> SyncState.Saving
            opened.offline -> SyncState.FromDevice(store.fileAccessLost, opened.fileUnreadable)
            else -> SyncState.InFile
        }
        settled = opened.vault.takeIf { !opened.needsSave }
        show(opened.vault, sync, opened.notices, opened.pendingNeedsOldPassword)
        if (opened.needsSave) requestSave(store)
    }

    private fun show(vault: Vault, sync: SyncState, notices: List<MergeNotice>, needsOldPassword: Boolean = false) {
        lossAccepted = false
        syncBeforeQuestion = null
        _state.value = SessionState.Open(vault, vaultName, sync, (laterNotices + notices).distinct(), needsOldPassword, draftWasSaved)
        laterNotices = emptyList()
        draftWasSaved = false
    }

    // Editing

    /** Visible at once, saved in the background. False if the user has to decide something first, see [SessionState.Open]. */
    fun edit(change: Vault.(now: Instant) -> Vault): Boolean {
        if (!mayEdit()) return false
        val open = _state.value as SessionState.Open
        val changed = open.vault.change(clock.instant())
        if (changed !== open.vault) {
            _state.value = open.copy(vault = changed, sync = SyncState.Saving)
            requestSave()
        }
        return true
    }

    /** False like [edit]. */
    fun startEditor(entryId: UUID?, folderId: UUID): Boolean {
        if (!mayEdit()) return false
        val vault = (_state.value as SessionState.Open).vault
        val original = entryId?.let { vault.entry(it)?.toDraft() ?: return false } ?: EntryDraft("", "", "", "", "")
        _editor.value = EntryEditor(entryId, folderId, original, original)
        return true
    }

    fun changeDraft(draft: EntryDraft) {
        _editor.value = _editor.value?.copy(draft = draft)
    }

    fun saveEditor() {
        val editor = _editor.value ?: return
        if (edit { now -> with(editor, now).first }) _editor.value = null
    }

    /** Call when the app goes to the background: Android can end it there at any time. The editor stays open and can still be discarded. */
    fun keepDraft() {
        val editor = _editor.value ?: return
        if (editor.draft == editor.kept) return
        var id: UUID? = null
        if (edit { now -> with(editor, now).also { id = it.second }.first }) _editor.value = editor.copy(kept = editor.draft, keptId = id)
    }

    /** Takes back what [keepDraft] wrote, except where something else changed it since. */
    fun dropEditor() {
        val editor = _editor.value ?: return
        _editor.value = null
        if (editor.kept == editor.original) return
        edit { now ->
            val id = editor.keptId ?: return@edit this
            val current = entry(id)?.toDraft() ?: return@edit this
            fun pick(field: EntryDraft.() -> String) = if (current.field() == editor.kept.field()) editor.original.field() else current.field()
            when {
                editor.entryId != null -> editEntry(id, EntryDraft(pick { title }, pick { userName }, pick { password }, pick { url }, pick { notes }), now)
                current == editor.kept -> deleteEntryForever(id, now)
                else -> this
            }
        }
    }

    private fun mayEdit(): Boolean {
        val open = _state.value as? SessionState.Open ?: return false
        if (open.needsOldPassword) return false
        if (open.vault.unknownElements.isEmpty() || lossAccepted) return true
        val question = SyncState.Waiting(KeepReason.UNKNOWN_DATA, accessLost = false)
        if (open.sync != question) {
            syncBeforeQuestion = open.sync
            _state.value = open.copy(sync = question)
        }
        return false
    }

    /** Writes only what the user changed: a merge can have changed the rest of the entry meanwhile. */
    private fun Vault.with(editor: EntryEditor, now: Instant): Pair<Vault, UUID?> {
        val id = editor.keptId
        val draft = editor.draft
        val kept = editor.kept
        if (draft == kept) return this to id
        val current = id?.let { entry(it) }?.toDraft()
        if (id == null || current == null) return addEntry(folder(editor.folderId)?.uuid ?: root.uuid, draft, now)
        fun pick(field: EntryDraft.() -> String) = if (draft.field() == kept.field()) current.field() else draft.field()
        return editEntry(id, EntryDraft(pick { title }, pick { userName }, pick { password }, pick { url }, pick { notes }), now) to id
    }

    // Saving

    private fun requestSave(store: VaultStore? = this.store) {
        saveAgain = true
        if (saving?.isActive == true || store == null) return
        saving = scope.launch { while (saveAgain) save(store) }
    }

    private suspend fun save(store: VaultStore) {
        saveAgain = false
        val open = _state.value as? SessionState.Open ?: return
        val replace = replaceUnreadable
        replaceUnreadable = false
        _state.value = open.copy(sync = SyncState.Saving)
        val result = try {
            if (replace) store.replaceUnreadableFile(open.vault, lossAccepted) else store.save(open.vault, lossAccepted)
        } catch (_: IOException) {
            _state.value = (_state.value as? SessionState.Open ?: return).copy(sync = SyncState.NotStored)
            return
        }
        adopt(open, result, store)
    }

    /** Continues with [result] of saving [before], unless the vault was edited meanwhile. Then the edits are saved next. */
    private fun adopt(before: SessionState.Open, result: SaveResult, store: VaultStore) {
        val nothingWasWaiting = before.vault === settled
        settled = before.vault
        val notices = (result as? SaveResult.Saved)?.notices.orEmpty()
        val now = _state.value as? SessionState.Open
        if (now == null) {
            laterNotices = laterNotices + notices
            return
        }
        var sync = syncAfter(result, store)
        // Trying again without having changed anything does not leave anything waiting.
        if (before.sync is SyncState.FromDevice && nothingWasWaiting && sync is SyncState.Waiting) {
            when (sync.reason) {
                KeepReason.UNREACHABLE -> sync = SyncState.FromDevice(sync.accessLost, before.sync.fileUnreadable)
                KeepReason.REMOTE_PASSWORD_CHANGED, KeepReason.REMOTE_DAMAGED -> sync = SyncState.FromDevice(accessLost = false, fileUnreadable = true)
                else -> Unit
            }
        }
        if ((result as? SaveResult.KeptOnDevice)?.reason == KeepReason.UNKNOWN_DATA) {
            lossAccepted = false
            syncBeforeQuestion = null
        }
        val edited = now.vault !== before.vault
        if (!edited) settled = result.vault
        _state.value = now.copy(
            vault = if (edited) now.vault else result.vault, sync = if (edited || saveAgain) SyncState.Saving else sync,
            notices = (now.notices + notices).distinct(),
        )
    }

    private fun syncAfter(result: SaveResult, store: VaultStore): SyncState = when (result) {
        is SaveResult.Saved -> SyncState.InFile
        is SaveResult.KeptOnDevice -> SyncState.Waiting(result.reason, store.fileAccessLost)
    }

    /** Does nothing if everything is in the file. */
    fun retrySave() {
        val open = _state.value as? SessionState.Open ?: return
        if (open.sync == SyncState.InFile || open.needsOldPassword || syncBeforeQuestion != null) return
        requestSave()
    }

    fun acceptUnknownLoss() {
        val open = _state.value as? SessionState.Open ?: return
        lossAccepted = true
        val before = syncBeforeQuestion
        syncBeforeQuestion = null
        if (before != null) _state.value = open.copy(sync = before) else requestSave()
    }

    /** The answer "change nothing" to the question about unknown data. */
    fun keepUnknownData() {
        val open = _state.value as? SessionState.Open ?: return
        _state.value = open.copy(sync = syncBeforeQuestion ?: return)
        syncBeforeQuestion = null
    }

    /** Only after the user agreed: changes made elsewhere may be in the file. */
    fun replaceUnreadableFile() {
        replaceUnreadable = true
        requestSave()
    }

    // Master password and file

    /** After [KeepReason.REMOTE_PASSWORD_CHANGED]. False if [password] does not open the file either. */
    suspend fun useFilePassword(password: String): Boolean = exclusive { store, open ->
        requireNoOldPassword(open)
        val result = store.saveWithNewPassword(open.vault, password, lossAccepted)
        adopt(open, result, store)
        if (result is SaveResult.Saved) settings.tryUpdate { it.copy(sealedPassword = null) }
        (result as? SaveResult.KeptOnDevice)?.reason != KeepReason.REMOTE_PASSWORD_CHANGED
    }

    suspend fun recoverPending(oldPassword: String): Boolean = exclusive { store, open ->
        if (!open.needsOldPassword) return@exclusive true
        val recovered = try {
            store.recoverPending(open.vault, oldPassword)
        } catch (_: VaultException) {
            return@exclusive false
        }
        // Locked meanwhile: the changes stay on the device as they were and are asked for again.
        if (_state.value !is SessionState.Open) throw LockedException()
        show(recovered, store)
        true
    }

    suspend fun discardPending() = exclusive { store, open ->
        if (!open.needsOldPassword) return@exclusive
        store.discardPending()
        (_state.value as? SessionState.Open)?.let { _state.value = it.copy(needsOldPassword = false) }
    }

    /** Null if [current] is wrong. */
    suspend fun changeMasterPassword(current: String, new: String): SaveResult? = exclusive { store, open ->
        requireNoOldPassword(open)
        if (!store.checkPassword(current)) return@exclusive null
        val result = store.changeMasterPassword(open.vault, new)
        adopt(open, result, store)
        if (result is SaveResult.Saved) settings.tryUpdate { it.copy(sealedPassword = null) }
        result
    }

    suspend fun checkPassword(masterPassword: String): Boolean = exclusive { store, _ -> store.checkPassword(masterPassword) }

    /** Continues with another file if it holds the same vault. What is on the device stays where it is. */
    suspend fun moveTo(location: VaultLocation, filePassword: String? = null): FileMatch = exclusive { store, open ->
        requireNoOldPassword(open)
        val old = checkNotNull(settings.data.first().location)
        val match = store.moveTo(places.file(location), filePassword)
        if (match == FileMatch.SAME) {
            settings.update { it.copy(location = location.copy(dir = old.dir), sealedPassword = it.sealedPassword.takeIf { filePassword == null }) }
            vaultName = location.name
            (_state.value as? SessionState.Open)?.let { _state.value = it.copy(vaultName = location.name) }
            if (old.uri != location.uri) places.release(old.uri)
            requestSave()
        } else if (old.uri != location.uri && match != FileMatch.UNREADABLE) {
            // With UNREADABLE the next step is to ask for its password.
            places.release(location.uri)
        }
        match
    }

    private fun requireNoOldPassword(open: SessionState.Open) {
        if (open.needsOldPassword) throw OldPasswordFirstException()
    }

    /**
     * Forgets the vault: location, fingerprint, the copies on the device and where backups go. Never touches the file. Throws
     * [IOException] if the device is full; then the vault stays, but the backups may have ended.
     */
    suspend fun disconnect() = withContext(NonCancellable) {
        // Locking can come in between, so this is what has to be in the file.
        val last = _state.value as? SessionState.Open
        val accepted = lossAccepted
        closing?.join()
        mutex.withLock {
            val location = settings.data.first().location ?: return@withLock
            saveAgain = false
            saving?.join()
            val latest = (_state.value as? SessionState.Open ?: last)?.takeIf { !it.needsOldPassword }?.vault
            if (latest != null && latest !== settled) {
                try {
                    store?.save(latest, accepted)
                    settled = latest
                } catch (_: IOException) {
                    // As with every change that cannot be stored.
                }
            }
            places.endBackups()
            settings.update {
                it.copy(location = null, sealedPassword = null, lastPasswordUnlock = null, lastPasswordBoot = null, fasterUnlockDeclined = false, backupFolder = null, googleBackup = false)
            }
            store?.close()
            store = null
            settled = null
            _editor.value = null
            laterNotices = emptyList()
            draftWasSaved = false
            places.deleteCopies(location)
            places.release(location.uri)
            _state.value = SessionState.NoVault
        }
    }

    /** Waits for a running save, so that [block] and the background do not both continue from the same vault. */
    private suspend fun <T> exclusive(block: suspend (VaultStore, SessionState.Open) -> T): T = withContext(NonCancellable) {
        mutex.withLock {
            saving?.join()
            val open = _state.value as? SessionState.Open ?: throw LockedException()
            block(checkNotNull(store), open)
        }
    }

    // Closing

    fun noticesSeen() {
        val open = _state.value as? SessionState.Open ?: return
        _state.value = open.copy(notices = emptyList(), draftWasSaved = false)
    }

    /** Takes effect at once. A changed draft is saved as if the user had tapped save, the rest happens in the background. */
    fun lock() {
        if (opening) {
            lockAfterOpening = true
            return
        }
        val open = _state.value as? SessionState.Open ?: return
        val store = checkNotNull(store)
        val editor = _editor.value
        var vault = open.vault
        if (editor != null && !open.needsOldPassword) vault = vault.with(editor, clock.instant()).first
        val draftAdded = editor != null && !open.needsOldPassword && editor.draft != editor.original
        // Without consent nothing may be dropped from the file.
        val onlyOnDevice = vault.unknownElements.isNotEmpty() && !lossAccepted
        val accepted = lossAccepted
        _editor.value = null
        _state.value = SessionState.Locked(vaultName)
        closing = scope.launch(NonCancellable) {
            mutex.withLock {
                saveAgain = false
                saving?.join()
                // Disconnected meanwhile. That saved everything first.
                if (this@VaultSession.store !== store) return@withLock
                if (vault === settled) draftWasSaved = draftAdded else if (!open.needsOldPassword) {
                    try {
                        val result = if (onlyOnDevice) store.keepOnDevice(vault) else store.save(vault, accepted)
                        laterNotices = laterNotices + (result as? SaveResult.Saved)?.notices.orEmpty()
                        draftWasSaved = draftAdded
                    } catch (_: IOException) {
                        // Nowhere left to store it. The user has seen NotStored if it was so before.
                    }
                }
                settled = null
                store.close()
            }
        }
    }
}
