package eu.clearpass.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.backup.VaultCopy
import eu.clearpass.app.cloud.CloudMessage
import eu.clearpass.app.cloud.CloudProblem
import eu.clearpass.app.cloud.CloudService
import eu.clearpass.app.cloud.SavedBackup
import eu.clearpass.app.session.UnlockResult
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.ActionRow
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.SectionTitle
import eu.clearpass.app.ui.components.rememberCreateFile
import eu.clearpass.app.ui.components.rememberOpenFile
import eu.clearpass.app.ui.entry.formatTime
import eu.clearpass.app.ui.settings.CloudMessageText
import eu.clearpass.app.ui.settings.rememberConnect
import eu.clearpass.app.ui.unlock.UnlockForm
import eu.clearpass.app.ui.unlock.rememberUnlocking
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.VaultException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Backup, its password, then the place of the new vault file. An existing file is never written to. */
@Composable
fun RestoreScreen(services: Services, onClose: () -> Unit) {
    var backup by remember { mutableStateOf<ByteArray?>(null) }
    var password by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<Pair<CloudService, List<SavedBackup>>?>(null) }
    var error by remember { mutableStateOf<Int?>(null) }

    val fromGoogle by produceState<VaultCopy?>(null) { value = services.googleCopy() }

    fun take(unreadable: Int, read: suspend () -> ByteArray?) {
        if (busy) return
        busy = true
        services.cloud.messageShown()
        services.scope.launch {
            val bytes = read()
            busy = false
            error = if (bytes == null) unreadable else if (!VaultCodec.isVault(bytes)) R.string.error_not_a_vault else null
            if (error == null) backup = bytes
        }
    }
    val choose = rememberOpenFile(services) { uri -> take(R.string.import_unreadable) { services.files.read(uri) } }
    fun look(service: CloudService) {
        if (busy) return
        busy = true
        error = null
        services.cloud.messageShown()
        services.scope.launch {
            val backups = services.cloud.backups(service)
            busy = false
            if (backups.isNullOrEmpty()) services.cloud.tell(if (backups == null) CloudMessage.NOT_READ else CloudMessage.NO_BACKUPS) else found = service to backups
        }
    }
    val place = rememberCreateFile(services) { uri ->
        val bytes = backup ?: return@rememberCreateFile
        val opensWith = password ?: return@rememberCreateFile
        busy = true
        services.scope.launch {
            val location = services.files.vault(uri)
            val result = location?.let { services.session.restore(it, bytes, opensWith) }
            busy = false
            // Once it is open, this screen is gone.
            error = if (result == null) R.string.file_read_only else result.errorText()
            if (result != null && result != UnlockResult.Ok) services.files.release(location.uri)
        }
    }
    val back = {
        if (!busy) {
            error = null
            if (password != null) password = null else if (backup != null) backup = null else if (found != null) found = null else onClose()
        }
    }
    BackHandler(onBack = back)
    ClearScreen(stringResource(R.string.setup_restore), back) {
        ScrollingContent {
            val bytes = backup
            val inCloud = found
            when {
                bytes == null && inCloud != null -> {
                    val (service, list) = inCloud
                    Text(stringResource(R.string.restore_state))
                    error?.let { ErrorText(it) }
                    // Only needed to tell the vaults of several devices apart.
                    val several = list.distinctBy { it.vaultId }.size > 1
                    ClearCard {
                        for (one in list) ActionRow(formatTime(one.savedAt), if (several) stringResource(R.string.restore_vault_id, one.vaultId.take(4)) else null) {
                            take(R.string.cloud_not_read) { services.cloud.read(service, one) }
                        }
                    }
                }
                bytes == null -> {
                    Text(stringResource(R.string.restore_choose_text))
                    error?.let { ErrorText(it) }
                    ClearButton(stringResource(R.string.restore_choose), choose, busy = busy)
                    CloudSources(services, ::look)
                    fromGoogle?.let { copy ->
                        ClearCard { ActionRow(stringResource(R.string.google_backup), formatTime(copy.savedAt)) { error = null; backup = copy.bytes } }
                    }
                }
                password == null -> {
                    val unlocking = rememberUnlocking(services) { text, _ -> check(bytes, text).also { if (it == UnlockResult.Ok) password = text } }
                    UnlockForm(unlocking, vaultName = null, offerFingerprint = false, hint = R.string.restore_password_text, button = R.string.restore_next)
                }
                else -> {
                    Text(stringResource(R.string.restore_place_text))
                    error?.let { ErrorText(it) }
                    ClearButton(stringResource(R.string.restore_place), { place("clearpass.kdbx") }, busy = busy)
                }
            }
        }
    }
}

/** Services that are connected already, and those that can be. */
@Composable
private fun CloudSources(services: Services, onLook: (CloudService) -> Unit) {
    val links by services.cloud.links.collectAsState()
    val offered = services.cloud.config.services
    if (offered.isEmpty()) return
    val connect = rememberConnect(services)
    SectionTitle(stringResource(R.string.cloud_section))
    Text(stringResource(R.string.restore_cloud_text))
    CloudMessageText(services)
    ClearCard {
        for (service in offered) {
            val link = links.firstOrNull { it.service == service }
            if (link != null && link.problem != CloudProblem.SIGN_IN_AGAIN) {
                ActionRow(stringResource(R.string.restore_from, service.title), link.account) { onLook(service) }
            } else ActionRow(stringResource(R.string.cloud_connect, service.title)) { connect(service) }
        }
    }
}

private suspend fun check(backup: ByteArray, password: String): UnlockResult = withContext(Dispatchers.Default) {
    try {
        VaultCodec.decode(backup, VaultCodec.credentials(password))
        UnlockResult.Ok
    } catch (e: VaultException) {
        UnlockResult.Failed(e.error)
    }
}
