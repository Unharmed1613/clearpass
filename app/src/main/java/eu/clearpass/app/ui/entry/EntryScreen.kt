package eu.clearpass.app.ui.entry

import android.content.ActivityNotFoundException
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.autofill.unlinkApp
import eu.clearpass.app.autofill.appLinks
import eu.clearpass.app.autofill.moreAddresses
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearIconButton
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.components.MoreMenu
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.vault.MoveDialog
import eu.clearpass.app.ui.vault.hiddenFields
import eu.clearpass.app.ui.vault.webAddress
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.moveEntry
import eu.clearpass.app.vault.recycleEntry
import eu.clearpass.app.vault.restoreEntry
import eu.clearpass.app.vault.filledDraft
import java.util.UUID

private enum class EntryDialog { MOVE, DELETE }

@Composable
fun EntryScreen(actions: VaultActions, vault: Vault, id: UUID) {
    // Gone after a merge. The screen closes in a moment.
    val entry = vault.entry(id) ?: return
    val fields = vault.filledDraft(entry)
    val folder = vault.folderOf(id) ?: return
    val inBin = vault.isInRecycleBin(id)
    val services = actions.services
    val navigator = services.navigator
    var dialog by remember { mutableStateOf<EntryDialog?>(null) }
    var unlinking by remember { mutableStateOf<String?>(null) }

    val recycled = stringResource(R.string.recycled)
    val undo = stringResource(R.string.undo)
    fun recycle() = actions.editEntry(id, {
        navigator.back()
        actions.undoable(recycled, undo) { actions.editEntry(id) { if (isInRecycleBin(id)) restoreEntry(id, it) else this } }
    }) { recycleEntry(id, it) }

    ClearScreen(fields.title.ifBlank { stringResource(R.string.untitled) }, { navigator.back() }, {
        if (!inBin) ClearIconButton(R.drawable.ic_edit, R.string.edit) { actions.openEditor(id, folder.uuid) }
        val history = R.string.history to { navigator.open(Screen.History(id)) }
        MoreMenu(
            if (inBin) listOf(
                R.string.restore to { actions.editEntry(id, { navigator.back() }) { if (isInRecycleBin(id)) restoreEntry(id, it) else this } },
                history, R.string.delete_forever to { dialog = EntryDialog.DELETE },
            ) else listOf(R.string.move to { dialog = EntryDialog.MOVE }, history, R.string.recycle to ::recycle),
        )
    }) {
        ScrollingContent {
            ClearCard {
                if (fields.userName.isNotEmpty()) TextRow(stringResource(R.string.user_name), fields.userName) {
                    ClearIconButton(R.drawable.ic_copy, R.string.copy_user_name) { services.copy(fields.userName, false) }
                }
                if (fields.password.isNotEmpty()) PasswordRow(fields.password) {
                    ClearIconButton(R.drawable.ic_copy, R.string.copy_password) { services.copy(fields.password, true) }
                }
                if (fields.url.isNotEmpty()) AddressRow(fields.url) { services.copy(fields.url, false) }
                // They count when filling in, just like the first one.
                for (address in entry.moreAddresses()) AddressRow(address) { services.copy(address, false) }
                if (fields.notes.isNotEmpty()) TextRow(stringResource(R.string.notes), fields.notes) {
                    // Notes often hold recovery codes.
                    ClearIconButton(R.drawable.ic_copy, R.string.copy_notes) { services.copy(fields.notes, true) }
                }
            }
            val apps = entry.appLinks().map { it.packageName }.distinct()
            if (apps.isNotEmpty()) {
                SectionTitle(stringResource(R.string.linked_apps))
                ClearCard {
                    for (app in apps) FieldRow(app, { if (!inBin) ClearIconButton(R.drawable.ic_close, R.string.unlink) { unlinking = app } }) {
                        Text(services.autofill.appName(app), color = LocalClearColors.current.heading)
                    }
                }
            }
            val more = entry.hiddenFields()
            val attachments = entry.binaries.size
            if (more > 0) Text(pluralStringResource(R.plurals.hidden_fields, more, more))
            if (attachments > 0) Text(pluralStringResource(R.plurals.hidden_attachments, attachments, attachments))
            entry.times?.lastModificationTime?.let {
                Text(stringResource(R.string.changed_at, formatTime(it)), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }

    unlinking?.let { app ->
        ConfirmDialog(
            stringResource(R.string.unlink_question, services.autofill.appName(app)), stringResource(R.string.unlink),
            { unlinking = null; actions.editEntry(id) { unlinkApp(id, app, it) } }, { unlinking = null },
        )
    }
    val close = { dialog = null }
    when (dialog) {
        EntryDialog.MOVE -> MoveDialog(vault, folder.uuid, null, { target ->
            actions.editEntry(id) { if (folder(target) == null) this else moveEntry(id, target, it) }
        }, close)
        EntryDialog.DELETE -> ConfirmDialog(
            stringResource(R.string.delete_question, fields.title.ifBlank { stringResource(R.string.untitled) }), stringResource(R.string.delete_forever),
            { close(); actions.editEntry(id, { navigator.back() }) { deleteEntryForever(id, it) } }, close,
        )
        null -> Unit
    }
}

@Composable
private fun AddressRow(text: String, onCopy: () -> Unit) {
    val browser = LocalUriHandler.current
    TextRow(stringResource(R.string.address), text) {
        webAddress(text)?.let { address ->
            ClearIconButton(R.drawable.ic_open, R.string.open_address) {
                try {
                    browser.openUri(address)
                } catch (_: ActivityNotFoundException) {
                    // No browser on this device.
                } catch (_: IllegalArgumentException) {
                    // The same, as Compose reports it.
                }
            }
        }
        ClearIconButton(R.drawable.ic_copy, R.string.copy_address, onCopy)
    }
}
