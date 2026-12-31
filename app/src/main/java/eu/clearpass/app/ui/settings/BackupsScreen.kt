package eu.clearpass.app.ui.settings

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.store.BackupCopy
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ActionRow
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.ui.components.SwitchRow
import eu.clearpass.app.ui.components.rememberCreateFile
import eu.clearpass.app.ui.components.rememberOpenFolder
import eu.clearpass.app.ui.entry.FieldRow
import eu.clearpass.app.ui.entry.formatTime
import eu.clearpass.app.ui.setup.ErrorText
import eu.clearpass.app.ui.theme.LocalClearColors
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupsScreen(actions: VaultActions, settings: AppSettings, open: SessionState.Open) {
    val services = actions.services
    val failed by services.backupFailed.collectAsState()
    var chosen by remember { mutableStateOf<BackupCopy?>(null) }
    var askGoogle by remember { mutableStateOf(false) }
    // The section it belongs to and what it says: the page is longer than the screen.
    var message by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // Looks again after each save.
    val copies by produceState<List<BackupCopy>?>(null, settings.location, open.vault, open.sync) {
        value = settings.location?.let { withContext(Dispatchers.IO) { services.backups(it) } }
    }
    fun useFolder(uri: String?) = services.scope.launch {
        val before = settings.backupFolder
        services.settings.tryUpdate { it.copy(backupFolder = uri) }
        if (before != null && before != uri) services.files.release(before)
    }
    val saveAs = rememberCreateFile(services) { uri ->
        val copy = chosen ?: return@rememberCreateFile
        services.scope.launch { message = R.string.backups to if (services.saveBackup(copy, uri)) R.string.backups_saved else R.string.backups_not_saved }
    }
    val export = rememberCreateFile(services) { uri ->
        val location = settings.location ?: return@rememberCreateFile
        services.scope.launch {
            // What was just changed belongs into it.
            services.session.state.first { (it as? SessionState.Open)?.sync != SyncState.Saving }
            message = R.string.backup_export to if (services.exportVault(location, uri)) R.string.backups_saved else R.string.backups_not_saved
        }
    }
    val chooseFolder = rememberOpenFolder(services) { uri -> if (services.files.folder(uri)) useFolder(uri.toString()) else message = R.string.backups_folder to R.string.backups_folder_failed }

    if (askGoogle) ConfirmDialog(
        stringResource(R.string.google_backup_ask), stringResource(R.string.switch_on),
        { askGoogle = false; services.scope.launch { services.settings.tryUpdate { it.copy(googleBackup = true) } } },
        { askGoogle = false }, title = stringResource(R.string.google_backup),
    )
    ClearScreen(stringResource(R.string.backup_title), { services.navigator.back() }) {
        ScrollingContent {
            Text(stringResource(R.string.backup_password_hint))
            Told(message, R.string.backup_export)
            ClearCard {
                ActionRow(stringResource(R.string.backup_export), stringResource(R.string.backup_export_detail)) {
                    // Until then the device holds two states that do not fit together.
                    if (open.needsOldPassword) actions.askOldPassword = true else export("clearpass-backup-${LocalDate.now(services.clock.withZone(ZoneId.systemDefault()))}.kdbx")
                }
            }
            CloudSection(services)
            SectionTitle(stringResource(R.string.google_backup_section))
            ClearCard {
                SwitchRow(stringResource(R.string.google_backup), settings.googleBackup, stringResource(R.string.google_backup_detail)) { on ->
                    if (on) askGoogle = true else services.scope.launch { services.settings.tryUpdate { it.copy(googleBackup = false) } }
                }
            }
            SectionTitle(stringResource(R.string.backups_folder))
            if (failed) ErrorText(R.string.backups_folder_failed) else Told(message, R.string.backups_folder)
            ClearCard {
                val inUse = settings.backupFolder != null
                ActionRow(stringResource(R.string.backups_folder_choose), if (inUse) stringResource(R.string.backups_folder_on) else null, chooseFolder)
                if (inUse) ActionRow(stringResource(R.string.backups_folder_off)) { useFolder(null) }
            }
            SectionTitle(stringResource(R.string.backups))
            Text(stringResource(R.string.backups_text))
            Told(message, R.string.backups)
            val list = copies.orEmpty()
            if (copies != null && list.isEmpty()) Text(stringResource(R.string.backups_none))
            if (list.isNotEmpty()) ClearCard {
                for (copy in list) FieldRow(formatTime(copy.savedAt), {
                    TextButton({
                        chosen = copy
                        saveAs("clearpass-backup-${copy.file.name}")
                    }) { Text(stringResource(R.string.backups_save_as)) }
                }) {}
            }
        }
    }
}

@Composable
private fun Told(message: Pair<Int, Int>?, section: Int) {
    val (at, text) = message ?: return
    if (at != section) return
    if (text == R.string.backups_saved) Text(stringResource(text), color = LocalClearColors.current.heading) else ErrorText(text)
}
