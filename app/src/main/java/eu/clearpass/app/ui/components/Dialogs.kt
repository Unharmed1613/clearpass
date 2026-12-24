package eu.clearpass.app.ui.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
fun ConfirmDialog(
    text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, title: String? = null,
    dismiss: String = stringResource(R.string.cancel), list: List<String> = emptyList(),
) =
    AlertDialog(
        onDismissRequest = onDismiss,
        title = title?.let { { Text(it) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Text(text)
                for (item in list) Text(item)
            }
        },
        confirmButton = { TextButton(onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text(dismiss) } },
    )

@Composable
fun MessageDialog(text: String, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.ok)) } },
)

/**
 * Asks for a master password. [onConfirm] returns the text for what went wrong, or null if the dialog is done.
 * It runs in [scope], so that it goes on when the screen closes.
 */
@Composable
fun PasswordDialog(
    text: String?, label: String, scope: CoroutineScope, onConfirm: suspend (String) -> Int?, onDone: () -> Unit, onDismiss: () -> Unit,
    title: String? = null, confirm: String = stringResource(R.string.ok), dismiss: String = stringResource(R.string.cancel),
    extra: Pair<String, () -> Unit>? = null,
) {
    val password = remember { TextFieldState() }
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun submit() {
        if (busy || password.text.isEmpty()) return
        busy = true
        scope.launch {
            error = onConfirm(password.text.toString())
            busy = false
            password.clearText()
            if (error == null) onDone()
        }
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = title?.let { { Text(it) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                if (text != null) Text(text)
                PasswordField(password, label, ::submit, Modifier.focusRequester(focus), error?.let { stringResource(it) })
            }
        },
        confirmButton = { TextButton(::submit, enabled = !busy) { Text(confirm) } },
        dismissButton = {
            if (extra != null) TextButton(extra.second, enabled = !busy) { Text(extra.first) }
            TextButton(onDismiss, enabled = !busy) { Text(dismiss) }
        },
    )
}

/** Asks for a name. An empty one is not accepted. */
@Composable
fun NameDialog(@StringRes title: Int, initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title)) },
        text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.folder_name)) }, singleLine = true) },
        confirmButton = { TextButton({ onSave(name.trim()); onDismiss() }, enabled = name.isNotBlank()) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Picks one of [choices]. Takes effect with the tap. */
@Composable
fun <T> ChoiceDialog(title: String, choices: List<Pair<T, String>>, selected: T?, onPick: (T) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for ((value, label) in choices) ChoiceRow(label, value == selected) { onPick(value); onDismiss() }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
)
