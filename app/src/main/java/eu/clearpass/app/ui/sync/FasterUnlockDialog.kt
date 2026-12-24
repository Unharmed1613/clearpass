package eu.clearpass.app.ui.sync

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import eu.clearpass.app.R
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.vault.KdfTuning
import eu.clearpass.app.vault.withFasterUnlock
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** Vaults from a computer can take very long to unlock on a phone. Offered until the user says no. */
@Composable
fun FasterUnlockDialog(actions: VaultActions, settings: AppSettings, open: SessionState.Open) {
    val services = actions.services
    var slowMillis by remember { mutableStateOf<Long?>(null) }
    if (settings.fasterUnlockDeclined) return
    LaunchedEffect(settings.location) {
        if (settings.location == null || services.measuredVault == settings.location) return@LaunchedEffect
        val millis = services.measureUnlock(open.vault)
        services.measuredVault = settings.location
        if (KdfTuning.isSlow(open.vault, millis)) slowMillis = millis
    }
    val millis = slowMillis ?: return
    ConfirmDialog(
        stringResource(R.string.faster_text, (millis / 1000.0).roundToInt(), (KdfTuning.TARGET_MILLIS / 1000).toInt()), stringResource(R.string.faster_yes),
        onConfirm = {
            slowMillis = null
            services.scope.launch {
                val rounds = services.measureRounds()
                actions.edit { withFasterUnlock(rounds) }
            }
        },
        onDismiss = {
            slowMillis = null
            services.scope.launch { services.settings.tryUpdate { it.copy(fasterUnlockDeclined = true) } }
        },
        title = stringResource(R.string.faster_title), dismiss = stringResource(R.string.faster_no),
    )
}
