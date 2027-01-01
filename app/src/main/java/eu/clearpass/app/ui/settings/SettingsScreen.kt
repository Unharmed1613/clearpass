package eu.clearpass.app.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.ui.FileDialog
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ActionRow
import eu.clearpass.app.ui.components.CheckRow
import eu.clearpass.app.ui.components.ChoiceDialog
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.PasswordDialog
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.ui.components.SwitchRow
import eu.clearpass.app.ui.unlock.sealPassword
import kotlinx.coroutines.launch

private enum class SettingsDialog { LEAVING, IDLE, CLIPBOARD, FINGERPRINT, OTHER_VAULT }

@Composable
fun SettingsScreen(actions: VaultActions, settings: AppSettings, open: SessionState.Open) {
    val services = actions.services
    val navigator = services.navigator
    val activity = LocalActivity.current
    val canUseFingerprint = remember { services.fingerprint.available }
    var dialog by remember { mutableStateOf<SettingsDialog?>(null) }
    fun update(change: (AppSettings) -> AppSettings) = services.scope.launch { services.settings.tryUpdate(change) }

    ClearScreen(stringResource(R.string.settings), { navigator.back() }) {
        ScrollingContent {
            SectionTitle(stringResource(R.string.set_locking))
            ClearCard {
                ActionRow(stringResource(R.string.set_leaving), duration(settings.lockAfterLeavingSeconds)) { dialog = SettingsDialog.LEAVING }
                SwitchRow(stringResource(R.string.set_screen_off), settings.lockOnScreenOff) { on -> update { it.copy(lockOnScreenOff = on) } }
                ActionRow(stringResource(R.string.set_idle), duration(settings.lockAfterIdleSeconds)) { dialog = SettingsDialog.IDLE }
                val sealed = settings.sealedPassword != null
                SwitchRow(
                    stringResource(R.string.set_fingerprint), sealed, stringResource(R.string.set_fingerprint_none).takeIf { !canUseFingerprint && !sealed },
                    enabled = canUseFingerprint || sealed,
                ) { on ->
                    if (on) dialog = SettingsDialog.FINGERPRINT else {
                        services.fingerprint.forget()
                        update { it.copy(sealedPassword = null) }
                    }
                }
                ActionRow(stringResource(R.string.set_clipboard), duration(settings.clearClipboardSeconds)) { dialog = SettingsDialog.CLIPBOARD }
            }
            SectionTitle(stringResource(R.string.set_fill))
            ClearCard { ActionRow(stringResource(R.string.set_fill_row)) { navigator.open(Screen.Autofill) } }
            SectionTitle(stringResource(R.string.set_vault))
            ClearCard {
                ActionRow(stringResource(R.string.set_change_password)) { navigator.open(Screen.ChangePassword) }
                ActionRow(stringResource(R.string.import_title), stringResource(R.string.import_from)) { navigator.open(Screen.Import) }
                ActionRow(stringResource(R.string.backup_title)) { navigator.open(Screen.Backups) }
                ActionRow(stringResource(R.string.sync_reselect), open.vaultName) { actions.pickFile() }
                ActionRow(stringResource(R.string.set_other_vault)) { dialog = SettingsDialog.OTHER_VAULT }
            }
        }
    }

    val links by services.cloud.links.collectAsState()
    val close = { dialog = null }
    when (dialog) {
        SettingsDialog.LEAVING -> DurationDialog(R.string.set_leaving, AppSettings.LEAVING_CHOICES, settings.lockAfterLeavingSeconds, { seconds ->
            update { it.copy(lockAfterLeavingSeconds = seconds) }
        }, close)
        SettingsDialog.IDLE -> DurationDialog(R.string.set_idle, AppSettings.IDLE_CHOICES, settings.lockAfterIdleSeconds, { seconds ->
            update { it.copy(lockAfterIdleSeconds = seconds) }
        }, close)
        SettingsDialog.CLIPBOARD -> DurationDialog(R.string.set_clipboard, AppSettings.CLIPBOARD_CHOICES, settings.clearClipboardSeconds, { seconds ->
            update { it.copy(clearClipboardSeconds = seconds) }
        }, close)
        SettingsDialog.FINGERPRINT -> PasswordDialog(
            null, stringResource(R.string.master_password), services.scope,
            { password ->
                actions.whileOpen {
                    if (services.session.checkPassword(password)) {
                        services.scope.launch { services.sealPassword(activity, password) }
                        null
                    } else R.string.password_wrong
                }
            },
            close, close, title = stringResource(R.string.set_fingerprint),
        )
        SettingsDialog.OTHER_VAULT -> OtherVaultDialog(open.wouldLose, links.isNotEmpty(), {
            close()
            services.scope.launch {
                val problem = actions.whileOpen {
                    services.session.disconnect()
                    services.fingerprint.forget()
                    navigator.reset()
                    null
                }
                if (problem != null) actions.fileDialog = FileDialog.Message(problem)
            }
        }, close)
        null -> Unit
    }
}

@Composable
private fun duration(seconds: Int): String = when {
    seconds == 0 -> stringResource(R.string.set_at_once)
    seconds % 60 == 0 -> pluralStringResource(R.plurals.minutes, seconds / 60, seconds / 60)
    else -> pluralStringResource(R.plurals.seconds, seconds, seconds)
}

@Composable
private fun DurationDialog(title: Int, choices: List<Int>, selected: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit) =
    ChoiceDialog(stringResource(title), choices.map { it to duration(it) }, selected, onPick, onDismiss)

/** What is in no file has to be given up separately. */
@Composable
private fun OtherVaultDialog(loss: Loss?, inCloud: Boolean, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var accepted by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.set_other_vault)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.set_other_vault_text))
                if (inCloud) Text(stringResource(R.string.set_other_vault_cloud))
                if (loss != null) {
                    Text(stringResource(loss.text))
                    CheckRow(stringResource(loss.accept), accepted) { accepted = it }
                }
            }
        },
        confirmButton = { TextButton(onConfirm, enabled = accepted || loss == null) { Text(stringResource(R.string.set_disconnect)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

private enum class Loss(val text: Int, val accept: Int) {
    CHANGES(R.string.set_other_vault_waiting, R.string.set_other_vault_accept),

    /** The file may be gone for good. */
    VAULT(R.string.set_other_vault_device, R.string.set_other_vault_device_accept),
}

private val SessionState.Open.wouldLose get() = when {
    needsOldPassword -> Loss.CHANGES
    sync is SyncState.FromDevice -> Loss.VAULT
    sync != SyncState.InFile -> Loss.CHANGES
    else -> null
}
