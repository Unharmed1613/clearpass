package eu.clearpass.app.ui.entry

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.restoreVersion
import eu.clearpass.app.vault.toDraft
import java.util.UUID

/** Earlier versions of an entry, newest first. */
@Composable
fun HistoryScreen(actions: VaultActions, vault: Vault, id: UUID) {
    val entry = vault.entry(id) ?: return
    val navigator = actions.services.navigator
    ClearScreen(stringResource(R.string.history), { navigator.back() }) {
        if (entry.history.isEmpty()) {
            Text(stringResource(R.string.history_empty), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            return@ClearScreen
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 640.dp), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                items(entry.history.asReversed()) { version ->
                    val fields = version.toDraft()
                    ClearCard {
                        version.times?.lastModificationTime?.let {
                            Text(formatTime(it), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = LocalClearColors.current.heading)
                        }
                        for ((label, text) in listOf(R.string.title to fields.title, R.string.user_name to fields.userName)) {
                            if (text.isNotEmpty()) TextRow(stringResource(label), text)
                        }
                        if (fields.password.isNotEmpty()) PasswordRow(fields.password)
                        for ((label, text) in listOf(R.string.address to fields.url, R.string.notes to fields.notes)) {
                            if (text.isNotEmpty()) TextRow(stringResource(label), text)
                        }
                        TextButton(
                            {
                                // A merge can have changed the history meanwhile, so the version itself is looked up again.
                                actions.editEntry(id, { navigator.back() }) { now ->
                                    val index = entry(id)!!.history.indexOf(version)
                                    if (index < 0) this else restoreVersion(id, index, now)
                                }
                            },
                            Modifier.padding(horizontal = 4.dp).align(Alignment.End),
                        ) { Text(stringResource(R.string.history_restore)) }
                    }
                }
            }
        }
    }
}
