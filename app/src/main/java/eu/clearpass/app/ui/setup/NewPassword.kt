package eu.clearpass.app.ui.setup

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import eu.clearpass.app.R
import eu.clearpass.app.ui.components.PasswordField

private const val GOOD_LENGTH = 12

/** A new master password, typed twice. */
class NewPassword {
    val first = TextFieldState()
    val second = TextFieldState()
    val isUsable get() = first.text.isNotEmpty() && first.text.contentEquals(second.text)
}

@Composable
fun NewPasswordFields(password: NewPassword, label: String) {
    PasswordField(password.first, label, {}, imeAction = ImeAction.Next)
    if (password.first.text.length in 1 until GOOD_LENGTH) Text(stringResource(R.string.password_short))
    // Only once enough is typed to tell. Otherwise it would complain from the first letter on.
    val differs = password.second.text.isNotEmpty() && !password.first.text.startsWith(password.second.text)
    PasswordField(password.second, stringResource(R.string.password_repeat), {}, error = if (differs) stringResource(R.string.password_mismatch) else null)
}
