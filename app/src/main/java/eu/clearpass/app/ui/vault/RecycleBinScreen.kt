package eu.clearpass.app.ui.vault

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import eu.clearpass.app.R
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ConfirmDialog
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.emptyRecycleBin
import eu.clearpass.app.vault.moveFolder
import eu.clearpass.app.vault.filledDraft

/** Folders in the bin and all entries in it, also those inside such a folder. */
@Composable
fun RecycleBinScreen(actions: VaultActions, vault: Vault) {
    val navigator = actions.services.navigator
    var asking by remember { mutableStateOf(false) }
    val bin = vault.recycleBinId?.let { vault.folder(it) }
    val folders = bin?.groups.orEmpty()
    val entries = remember(vault) {
        buildList<Pair<Entry, String>> {
            fun visit(folder: Group, path: String) {
                folder.entries.forEach { add(it to path) }
                folder.groups.forEach { visit(it, if (path.isEmpty()) it.name else "$path / ${it.name}") }
            }
            if (bin != null) visit(bin, "")
        }
    }
    fun restore(folder: Group) = actions.editFolder(folder.uuid) { now ->
        val previous = folder(folder.uuid)?.previousParentGroup?.takeIf { folder(it) != null && !isInRecycleBin(it) }
        if (isInRecycleBin(folder.uuid)) moveFolder(folder.uuid, previous ?: root.uuid, now) else this
    }

    ClearScreen(stringResource(R.string.recycle_bin), { navigator.back() }) {
        if (folders.isEmpty() && entries.isEmpty()) {
            Text(stringResource(R.string.bin_empty), Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center)
            return@ClearScreen
        }
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
            LazyColumn(Modifier.widthIn(max = 640.dp)) {
                item { TextButton({ asking = true }, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.bin_clear), color = LocalClearColors.current.error) } }
                items(folders, { it.uuid.toString() }) { folder ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ItemRow(folder.name, emptyList(), R.drawable.ic_folder, null, Modifier.weight(1f))
                        TextButton({ restore(folder) }, Modifier.padding(end = 8.dp)) { Text(stringResource(R.string.restore)) }
                    }
                }
                items(entries, { it.first.uuid.toString() }) { (entry, path) ->
                    val draft = vault.filledDraft(entry)
                    ItemRow(draft.title, listOf(draft.userName, path).filter { it.isNotEmpty() }, null, { navigator.open(Screen.Entry(entry.uuid)) })
                }
            }
        }
    }
    if (asking) ConfirmDialog(
        stringResource(R.string.bin_clear_question), stringResource(R.string.delete_forever),
        { asking = false; actions.edit { emptyRecycleBin(it) } }, { asking = false },
    )
}
