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
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.store.BackupCopy
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ActionRow
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.ui.components.rememberCreateFile
import eu.clearpass.app.ui.components.rememberOpenFolder
import eu.clearpass.app.ui.entry.FieldRow
import eu.clearpass.app.ui.entry.formatTime
import eu.clearpass.app.ui.setup.ErrorText
import eu.clearpass.app.ui.theme.LocalClearColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun BackupsScreen(actions: VaultActions, settings: AppSettings, open: SessionState.Open) {
    val services = actions.services
    val failed by services.backupFailed.collectAsState()
    var chosen by remember { mutableStateOf<BackupCopy?>(null) }
    var message by remember { mutableStateOf<Int?>(null) }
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
        services.scope.launch { message = if (services.saveBackup(copy, uri)) R.string.backups_saved else R.string.backups_not_saved }
    }
    val chooseFolder = rememberOpenFolder(services) { uri -> if (services.files.folder(uri)) useFolder(uri.toString()) else message = R.string.backups_folder_failed }

    ClearScreen(stringResource(R.string.backups), { services.navigator.back() }) {
        ScrollingContent {
            Text(stringResource(R.string.backups_text))
            message?.let { if (it == R.string.backups_saved) Text(stringResource(it), color = LocalClearColors.current.heading) else ErrorText(it) }
            SectionTitle(stringResource(R.string.backups_folder))
            if (failed) ErrorText(R.string.backups_folder_failed)
            ClearCard {
                val inUse = settings.backupFolder != null
                ActionRow(stringResource(R.string.backups_folder_choose), if (inUse) stringResource(R.string.backups_folder_on) else null, chooseFolder)
                if (inUse) ActionRow(stringResource(R.string.backups_folder_off)) { useFolder(null) }
            }
            SectionTitle(stringResource(R.string.backups))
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
