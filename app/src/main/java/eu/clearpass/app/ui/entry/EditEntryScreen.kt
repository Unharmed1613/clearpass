package eu.clearpass.app.ui.entry

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import eu.clearpass.app.R
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearIconButton
import eu.clearpass.app.ui.components.PasswordStyle
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.theme.LocalClearColors

/** Every letter goes straight into the draft of the session, which saves it when the vault locks. */
@Composable
fun EditEntryScreen(actions: VaultActions) {
    val session = actions.services.session
    val editor = session.editor.collectAsState().value ?: return
    val draft = editor.draft
    var asking by remember { mutableStateOf(false) }
    var visible by remember { mutableStateOf(false) }
    fun leave() {
        // Not from the composition: it can lag behind the last letter.
        val now = session.editor.value ?: return
        if (now.draft == now.original) actions.dropEditor() else asking = true
    }
    BackHandler { leave() }

    ClearScreen(
        stringResource(if (editor.entryId == null) R.string.new_entry else R.string.edit_title), ::leave,
        { TextButton(actions::saveEditor) { Text(stringResource(R.string.save), color = LocalClearColors.current.heading) } },
    ) {
        ScrollingContent {
            Field(R.string.title, draft.title, KeyboardOptions(KeyboardCapitalization.Sentences)) { session.changeDraft(session.current().copy(title = it)) }
            Field(R.string.user_name, draft.userName, plain(KeyboardType.Email)) { session.changeDraft(session.current().copy(userName = it)) }
            OutlinedTextField(
                draft.password, { session.changeDraft(session.current().copy(password = it)) }, Modifier.fillMaxWidth(),
                textStyle = LocalTextStyle.current.merge(PasswordStyle), label = { Text(stringResource(R.string.password)) },
                trailingIcon = {
                    androidx.compose.foundation.layout.Row {
                        if (visible) ClearIconButton(R.drawable.ic_hide, R.string.hide) { visible = false }
                        else ClearIconButton(R.drawable.ic_show, R.string.show) { visible = true }
                        ClearIconButton(R.drawable.ic_generate, R.string.generator) { actions.services.navigator.open(Screen.Generator) }
                    }
                },
                visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = plain(KeyboardType.Password), singleLine = true,
            )
            Field(R.string.address, draft.url, plain(KeyboardType.Uri)) { session.changeDraft(session.current().copy(url = it)) }
            // Notes often hold recovery codes.
            Field(R.string.notes, draft.notes, plain(KeyboardType.Text).copy(capitalization = KeyboardCapitalization.Sentences), singleLine = false) {
                session.changeDraft(session.current().copy(notes = it))
            }
        }
    }
    if (asking) ConfirmDialog(
        stringResource(R.string.discard_title), stringResource(R.string.discard), { asking = false; actions.dropEditor() }, { asking = false },
        dismiss = stringResource(R.string.keep_editing),
    )
}

private fun eu.clearpass.app.session.VaultSession.current() = editor.value?.draft ?: eu.clearpass.app.vault.EntryDraft("", "", "", "", "")

/** Without suggestions, so that the keyboard does not learn it. */
private fun plain(type: KeyboardType) = KeyboardOptions(autoCorrectEnabled = false, keyboardType = type)

@Composable
private fun Field(label: Int, value: String, options: KeyboardOptions, singleLine: Boolean = true, onChange: (String) -> Unit) = OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Content),
    label = { Text(stringResource(label)) }, keyboardOptions = options, singleLine = singleLine,
)
