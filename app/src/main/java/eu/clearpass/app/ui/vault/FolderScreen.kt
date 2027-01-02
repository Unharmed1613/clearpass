package eu.clearpass.app.ui.vault

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.keemobile.kotpass.models.Entry
import eu.clearpass.app.R
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.ui.Screen
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearIconButton
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.MoreMenu
import eu.clearpass.app.ui.components.NameDialog
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.vault.addFolder
import eu.clearpass.app.vault.moveFolder
import eu.clearpass.app.vault.recycleFolder
import eu.clearpass.app.vault.renameFolder
import eu.clearpass.app.vault.search
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.filledDraft
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One line of the list. [detail] is the user name, [path] tells for search results where the entry is. */
private class Row(val id: UUID, val isFolder: Boolean, val title: String, val detail: String, val path: String = "")

private enum class FolderDialog { NEW, RENAME, MOVE }

/** A folder, or what the search finds in the whole vault. [id] null: the root. */
@Composable
fun FolderScreen(actions: VaultActions, open: SessionState.Open, id: UUID?) {
    val vault = open.vault
    val folder = (if (id == null) vault.root else vault.folder(id)) ?: return
    val isRoot = folder.uuid == vault.root.uuid
    val navigator = actions.services.navigator
    val query = actions.search
    val locale = LocalConfiguration.current.locales[0]
    var dialog by remember { mutableStateOf<FolderDialog?>(null) }
    BackHandler(query.isNotEmpty()) { actions.search = "" }

    // Large vaults would make typing jerky, so this happens elsewhere.
    val rows by produceState<List<Row>?>(null, vault, folder.uuid, query, locale) {
        value = withContext(Dispatchers.Default) {
            if (query.isNotBlank()) {
                vault.search(query).map { it.row(vault, vault.folderOf(it.uuid)?.let { parent -> vault.pathOf(parent.uuid) }.orEmpty()) }
            } else {
                val list = vault.listFolder(folder.uuid, locale)
                list.folders.map { Row(it.uuid, true, it.name, "") } + list.entries.map { it.row(vault) }
            }
        }
    }

    val recycled = stringResource(R.string.recycled)
    val undo = stringResource(R.string.undo)
    fun recycle() {
        val parent = vault.parentOf(folder.uuid)?.uuid ?: return
        actions.editFolder(folder.uuid, {
            navigator.back()
            actions.undoable(recycled, undo) {
                actions.editFolder(folder.uuid) { moveFolder(folder.uuid, if (folder(parent) == null) root.uuid else parent, it) }
            }
        }) { recycleFolder(folder.uuid, it) }
    }

    val name = if (isRoot) open.vaultName.removeSuffix(".kdbx") else folder.name
    ClearScreen(name, if (isRoot) null else ({ navigator.back() }), {
        val here = if (isRoot) emptyList() else listOf(
            R.string.folder_rename to { dialog = FolderDialog.RENAME }, R.string.folder_move to { dialog = FolderDialog.MOVE }, R.string.folder_recycle to ::recycle,
        )
        MoreMenu(
            here + listOf(
                R.string.generator to { navigator.open(Screen.Generator) },
                R.string.recycle_bin to { navigator.open(Screen.RecycleBin) },
                R.string.settings to { navigator.open(Screen.Settings) },
                R.string.info_page_title to { navigator.open(Screen.Info) },
                R.string.lock to {
                    actions.services.askForFingerprint = false
                    actions.services.session.lock()
                },
            ),
        )
    }) {
        Box(Modifier.weight(1f).fillMaxWidth(), Alignment.TopCenter) {
            Column(Modifier.fillMaxSize().widthIn(max = 640.dp)) {
                SearchField(query) { actions.search = it }
                val list = rows
                when {
                    list == null -> Unit
                    list.isEmpty() -> Text(
                        stringResource(if (query.isNotBlank()) R.string.search_nothing else R.string.vault_empty),
                        Modifier.fillMaxWidth().padding(32.dp), textAlign = TextAlign.Center,
                    )
                    // The space at the bottom keeps the last line clear of the button.
                    else -> LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 96.dp)) {
                        items(list, { it.id.toString() }) { row -> VaultRow(row) { navigator.open(if (row.isFolder) Screen.Folder(row.id) else Screen.Entry(row.id)) } }
                    }
                }
            }
            AddButton({ actions.openEditor(null, folder.uuid) }, { dialog = FolderDialog.NEW }, Modifier.align(Alignment.BottomEnd).padding(16.dp))
        }
    }

    val close = { dialog = null }
    when (dialog) {
        FolderDialog.NEW -> NameDialog(R.string.new_folder, "", { name -> actions.editFolder(folder.uuid) { addFolder(folder.uuid, name, it).first } }, close)
        FolderDialog.RENAME -> NameDialog(R.string.folder_rename, folder.name, { name -> actions.editFolder(folder.uuid) { renameFolder(folder.uuid, name, it) } }, close)
        FolderDialog.MOVE -> MoveDialog(vault, vault.parentOf(folder.uuid)?.uuid, folder.uuid, { target ->
            actions.editFolder(folder.uuid) { if (folder(target) == null || isInside(target, folder.uuid)) this else moveFolder(folder.uuid, target, it) }
        }, close)
        null -> Unit
    }
}

private fun Entry.row(vault: Vault, path: String = "") = vault.filledDraft(this).let { Row(uuid, false, it.title, it.userName, path) }

@Composable
private fun VaultRow(row: Row, onClick: () -> Unit) =
    ItemRow(row.title, listOf(row.detail, row.path).filter { it.isNotEmpty() }, if (row.isFolder) R.drawable.ic_folder else null, onClick)

/** An entry or a folder in a list. */
@Composable
fun ItemRow(title: String, details: List<String>, icon: Int?, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = LocalClearColors.current
    Row(
        modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)).heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        if (icon != null) Icon(painterResource(icon), stringResource(R.string.folder), tint = colors.mark)
        Column(Modifier.weight(1f)) {
            Text(title.ifBlank { stringResource(R.string.untitled) }, color = colors.heading, maxLines = 2, overflow = TextOverflow.Ellipsis)
            for (detail in details) Text(detail, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
fun SearchField(query: String, onChange: (String) -> Unit) = OutlinedTextField(
    query, onChange, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    placeholder = { Text(stringResource(R.string.search)) },
    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
    trailingIcon = if (query.isEmpty()) null else ({ ClearIconButton(R.drawable.ic_close, R.string.search_clear) { onChange("") } }),
    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Search), singleLine = true, shape = RoundedCornerShape(18.dp),
)

@Composable
private fun AddButton(onEntry: () -> Unit, onFolder: () -> Unit, modifier: Modifier) {
    val colors = LocalClearColors.current
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        FloatingActionButton({ expanded = true }, containerColor = colors.action, contentColor = colors.onAction) {
            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.add))
        }
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem({ Text(stringResource(R.string.new_entry)) }, { expanded = false; onEntry() })
            DropdownMenuItem({ Text(stringResource(R.string.new_folder)) }, { expanded = false; onFolder() })
        }
    }
}
