package eu.clearpass.app.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.backup.VaultCopy
import eu.clearpass.app.session.UnlockResult
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearOutlinedButton
import eu.clearpass.app.ui.components.rememberCreateFile
import eu.clearpass.app.ui.components.rememberOpenFile
import eu.clearpass.app.ui.entry.formatTime
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.vault.OpenError
import kotlinx.coroutines.launch

/** The file the user picked, and whether a new vault goes into it. */
private data class Picked(val location: VaultLocation, val isNew: Boolean)

private val pickedSaver = listSaver<Picked?, Any>(
    save = { p -> if (p == null) emptyList() else listOf(p.location.uri, p.location.name, p.location.dir, p.isNew) },
    restore = { (uri, name, dir, isNew) -> Picked(VaultLocation(uri as String, name as String, dir as String), isNew as Boolean) },
)

/** Without a vault: where it should be, then the master password. */
@Composable
fun SetupScreen(services: Services) {
    var picked by rememberSaveable(stateSaver = pickedSaver) { mutableStateOf(null) }
    var restoring by rememberSaveable { mutableStateOf(false) }
    var readOnly by rememberSaveable { mutableStateOf(false) }
    fun use(uri: android.net.Uri, isNew: Boolean) {
        services.scope.launch {
            val location = services.files.vault(uri)
            readOnly = location == null
            picked = location?.let { Picked(it, isNew) }
        }
    }
    val fromGoogle by produceState<VaultCopy?>(null) { value = services.googleCopy() }
    val create = rememberCreateFile(services) { use(it, isNew = true) }
    val open = rememberOpenFile(services) { use(it, isNew = false) }
    fun leave() {
        picked?.let { services.files.release(it.location.uri) }
        picked = null
    }

    if (restoring) {
        RestoreScreen(services) { restoring = false }
        return
    }
    val current = picked
    if (current != null) {
        if (current.isNew) CreateVaultScreen(services, current.location, ::leave) else OpenVaultScreen(services, current.location, ::leave)
        return
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 480.dp).padding(24.dp), Arrangement.spacedBy(16.dp)) {
            Text(
                stringResource(R.string.app_name), Modifier.semantics { heading() },
                color = LocalClearColors.current.heading, style = MaterialTheme.typography.headlineLarge,
            )
            Text(stringResource(R.string.setup_intro), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            if (readOnly) ErrorText(R.string.file_read_only)
            val copy = fromGoogle
            if (copy != null) {
                // Otherwise the user takes the vault for lost and makes a new one.
                Text(stringResource(R.string.setup_copy_there, formatTime(copy.savedAt)), style = MaterialTheme.typography.bodyLarge)
                ClearButton(stringResource(R.string.setup_restore), { restoring = true })
                ClearOutlinedButton(stringResource(R.string.setup_create), { create("clearpass.kdbx") })
            } else ClearButton(stringResource(R.string.setup_create), { create("clearpass.kdbx") })
            ClearOutlinedButton(stringResource(R.string.setup_open), open)
            if (copy == null) TextButton({ restoring = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.setup_restore)) }
            Text(stringResource(R.string.setup_where), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Read out as soon as it appears. */
@Composable
fun ErrorText(text: Int) =
    Text(stringResource(text), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = LocalClearColors.current.error)

/** Null if it worked. */
fun UnlockResult.errorText(): Int? = when (this) {
    UnlockResult.Ok -> null
    UnlockResult.FileNotEmpty -> R.string.error_not_empty
    UnlockResult.NotStored -> R.string.sync_not_stored
    is UnlockResult.Unreachable -> if (accessLost) R.string.sync_access_lost else R.string.error_unreachable
    is UnlockResult.Failed -> when (error) {
        OpenError.WrongPasswordOrDamaged -> R.string.error_password
        OpenError.NotAVault -> R.string.error_not_a_vault
        OpenError.UnsupportedVersion -> R.string.error_version
        OpenError.UnsupportedContent -> R.string.error_content
    }
}
