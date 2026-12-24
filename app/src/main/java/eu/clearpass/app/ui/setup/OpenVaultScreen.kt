package eu.clearpass.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.unlock.UnlockForm
import eu.clearpass.app.ui.unlock.rememberUnlocking

@Composable
fun OpenVaultScreen(services: Services, location: VaultLocation, onBack: () -> Unit) {
    val unlocking = rememberUnlocking(services) { password, _ -> services.session.connect(location, password) }
    // The file is still needed until the vault is open.
    val back = { if (!unlocking.busy) onBack() }
    BackHandler(onBack = back)
    ClearScreen(stringResource(R.string.open_title), back) {
        ScrollingContent { UnlockForm(unlocking, location.name, offerFingerprint = services.fingerprint.available) }
    }
}
