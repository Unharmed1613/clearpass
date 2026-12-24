package eu.clearpass.app.ui

import android.net.Uri
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import eu.clearpass.app.R
import eu.clearpass.app.session.LockedException
import eu.clearpass.app.session.OldPasswordFirstException
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.FileMatch
import eu.clearpass.app.vault.Vault
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A dialog about the vault file that the user opened with a button. */
sealed interface FileDialog {
    data object Replace : FileDialog
    data object NewPassword : FileDialog

    /** The file that was picked opens with another password. */
    data class PasswordOf(val picked: VaultLocation) : FileDialog
    data class Message(val text: Int) : FileDialog
}

/**
 * What the screens of the open vault do. Forgotten when locking, and so is the search text.
 * The session can ask the user something before the first change. Then the change waits here for the answer.
 */
class VaultActions(val services: Services) {
    private val session = services.session
    val messages = SnackbarHostState()

    var search by mutableStateOf("")
    var fileDialog by mutableStateOf<FileDialog?>(null)
    var askUnknownData by mutableStateOf(true)
    var askOldPassword by mutableStateOf(true)
    private var waiting: (() -> Boolean)? = null

    /** Opens the file picker. Set by the screen, which owns the connection to it. */
    var openPicker: () -> Unit = {}

    fun pickFile() {
        if ((session.state.value as? SessionState.Open)?.needsOldPassword == true) askOldPassword = true else openPicker()
    }

    fun edit(then: () -> Unit = {}, change: Vault.(now: Instant) -> Vault) = attempt { session.edit(change).also { if (it) then() } }

    /** Does nothing if the entry is gone meanwhile. */
    fun editEntry(id: UUID, then: () -> Unit = {}, change: Vault.(now: Instant) -> Vault) = edit(then) { if (entry(id) == null) this else change(it) }

    /** Does nothing if the folder is gone meanwhile. */
    fun editFolder(id: UUID, then: () -> Unit = {}, change: Vault.(now: Instant) -> Vault) = edit(then) { if (folder(id) == null) this else change(it) }

    fun openEditor(entryId: UUID?, folderId: UUID) = attempt {
        session.startEditor(entryId, folderId).also { if (it) services.navigator.open(Screen.EditEntry) }
    }

    fun saveEditor() = attempt {
        session.saveEditor()
        (session.editor.value == null).also { if (it) leaveEditor() }
    }

    fun dropEditor() {
        session.dropEditor()
        leaveEditor()
    }

    private fun leaveEditor() = services.navigator.keepOnly { it != Screen.EditEntry }

    private fun attempt(action: () -> Boolean) {
        if (action()) return
        val open = session.state.value as? SessionState.Open ?: return
        if (open.needsOldPassword) {
            askOldPassword = true
        } else {
            waiting = action
            askUnknownData = true
        }
    }

    fun acceptUnknownLoss() {
        session.acceptUnknownLoss()
        waiting?.also { waiting = null }?.invoke()
    }

    fun keepUnknownData() {
        waiting = null
        askUnknownData = false
        session.keepUnknownData()
    }

    fun undoable(message: String, undo: String, onUndo: () -> Unit) {
        services.scope.launch {
            messages.currentSnackbarData?.dismiss()
            if (messages.showSnackbar(message, undo, duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) onUndo()
        }
    }

    fun filePicked(uri: Uri) {
        services.scope.launch {
            val picked = services.files.vault(uri)
            if (picked == null) fileDialog = FileDialog.Message(R.string.file_read_only) else whileOpen { moveTo(picked, null) }?.let { fileDialog = FileDialog.Message(it) }
        }
    }

    /** What went wrong as text, or null. Asks for the password of the file if necessary. */
    suspend fun moveTo(picked: VaultLocation, password: String?): Int? = when (session.moveTo(picked, password)) {
        FileMatch.SAME -> null
        FileMatch.OTHER_VAULT -> R.string.other_vault
        FileMatch.UNREACHABLE -> R.string.error_unreachable
        FileMatch.UNREADABLE -> if (password != null) R.string.file_password_wrong else {
            fileDialog = FileDialog.PasswordOf(picked)
            null
        }
    }

    /** The user does not know the password of the picked file. */
    fun dropPicked(picked: VaultLocation) {
        fileDialog = null
        services.scope.launch {
            // It can be the same file as before.
            if (services.settings.data.first().location?.uri != picked.uri) services.files.release(picked.uri)
        }
    }

    /** [block] returns the text for what went wrong, or null. Locking meanwhile ends it quietly. */
    suspend fun whileOpen(block: suspend () -> Int?): Int? = try {
        block()
    } catch (_: LockedException) {
        null
    } catch (_: OldPasswordFirstException) {
        askOldPassword = true
        null
    } catch (_: IOException) {
        R.string.sync_not_stored
    }
}
