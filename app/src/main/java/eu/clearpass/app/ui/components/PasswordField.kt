package eu.clearpass.app.ui.components

import android.view.View
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import eu.clearpass.app.R

/** For master passwords. [state] must come from `remember`, never from `rememberTextFieldState`, which would save it to disk. */
@Composable
fun PasswordField(
    state: TextFieldState, label: String, onDone: () -> Unit, modifier: Modifier = Modifier, error: String? = null, imeAction: ImeAction = ImeAction.Done,
) {
    var visible by remember { mutableStateOf(false) }
    // Another password manager must not offer to keep the master password. Dialogs have a window of their own, so this is not left to the activity.
    val view = LocalView.current
    SideEffect { view.rootView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS }
    OutlinedSecureTextField(
        state, modifier.fillMaxWidth(), label = { Text(label) }, isError = error != null,
        supportingText = error?.let { { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }) } },
        trailingIcon = {
            if (visible) ClearIconButton(R.drawable.ic_hide, R.string.hide) { visible = false }
            else ClearIconButton(R.drawable.ic_show, R.string.show) { visible = true }
        },
        textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password, imeAction = imeAction),
        onKeyboardAction = if (imeAction == ImeAction.Done) ({ onDone() }) else null,
    )
}
