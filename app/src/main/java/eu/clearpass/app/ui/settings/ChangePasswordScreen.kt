package eu.clearpass.app.ui.settings

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import eu.clearpass.app.R
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.store.SaveResult
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.CheckRow
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.PasswordField
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.setup.ErrorText
import eu.clearpass.app.ui.setup.NewPassword
import eu.clearpass.app.ui.setup.NewPasswordFields
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.ui.unlock.sealPassword
import kotlinx.coroutines.launch

@Composable
fun ChangePasswordScreen(actions: VaultActions, settings: AppSettings) {
    val services = actions.services
    val activity = LocalActivity.current
    val current = remember { TextFieldState() }
    val new = remember { NewPassword() }
    val offerFingerprint = remember { services.fingerprint.available }
    var useFingerprint by remember { mutableStateOf(settings.sealedPassword != null) }
    var busy by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }

    fun change() {
        busy = true
        error = null
        services.scope.launch {
            val text = new.first.text.toString()
            error = actions.whileOpen {
                val result = services.session.changeMasterPassword(current.text.toString(), text)
                done = result is SaveResult.Saved
                result.errorText()
            }
            busy = false
            current.clearText()
            if (!done) return@launch
            new.first.clearText()
            new.second.clearText()
            if (offerFingerprint && useFingerprint) services.sealPassword(activity, text)
        }
    }
    ClearScreen(stringResource(R.string.set_change_password), { services.navigator.back() }) {
        ScrollingContent {
            if (done) {
                Text(
                    stringResource(R.string.change_done), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = LocalClearColors.current.heading,
                )
                ClearButton(stringResource(R.string.ok), { services.navigator.back() })
                return@ScrollingContent
            }
            Text(stringResource(R.string.create_warning), color = LocalClearColors.current.heading)
            PasswordField(current, stringResource(R.string.change_current), {}, imeAction = ImeAction.Next)
            NewPasswordFields(new, stringResource(R.string.change_new))
            if (offerFingerprint) ClearCard { CheckRow(stringResource(R.string.unlock_next_fingerprint), useFingerprint) { useFingerprint = it } }
            error?.let { ErrorText(it) }
            ClearButton(stringResource(R.string.change_button), ::change, enabled = current.text.isNotEmpty() && new.isUsable, busy = busy)
        }
    }
}

/** Null if the change is in the file. */
private fun SaveResult?.errorText(): Int? = when (this) {
    null -> R.string.password_wrong
    is SaveResult.Saved -> null
    is SaveResult.KeptOnDevice -> when (reason) {
        KeepReason.UNREACHABLE -> R.string.change_unreachable
        KeepReason.WRITE_NOT_CONFIRMED -> R.string.change_unclear
        else -> R.string.change_not_now
    }
}
