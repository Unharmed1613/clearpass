package eu.clearpass.app.ui.setup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.session.UnlockResult
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.CheckRow
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.ui.unlock.sealPassword
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

@Composable
fun CreateVaultScreen(services: Services, location: VaultLocation, onBack: () -> Unit) {
    val activity = LocalActivity.current
    val password = remember { NewPassword() }
    var understood by remember { mutableStateOf(false) }
    var useFingerprint by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    // Measured while the user is typing.
    val rounds = remember { services.scope.async { services.measureRounds() } }
    val offerFingerprint = remember { services.fingerprint.available }

    fun create() {
        busy = true
        services.scope.launch {
            val text = password.first.text.toString()
            val result = services.session.create(location, text, rounds.await())
            busy = false
            error = result.errorText()
            if (result == UnlockResult.Ok && useFingerprint) services.sealPassword(activity, text)
        }
    }
    // The file is still needed until the vault is created.
    val back = { if (!busy) onBack() }
    BackHandler(onBack = back)
    ClearScreen(stringResource(R.string.create_title), back) {
        ScrollingContent {
            Text(stringResource(R.string.create_warning), color = LocalClearColors.current.heading)
            NewPasswordFields(password, stringResource(R.string.master_password))
            ClearCard {
                CheckRow(stringResource(R.string.create_understood), understood) { understood = it }
                if (offerFingerprint) CheckRow(stringResource(R.string.unlock_next_fingerprint), useFingerprint) { useFingerprint = it }
            }
            error?.let { ErrorText(it) }
            ClearButton(stringResource(R.string.create_button), ::create, enabled = password.isUsable && understood, busy = busy)
        }
    }
}
