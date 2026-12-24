package eu.clearpass.app.ui.vault

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import app.keemobile.kotpass.models.Group
import eu.clearpass.app.R
import eu.clearpass.app.ui.components.ChoiceDialog
import eu.clearpass.app.vault.Vault
import java.util.UUID

/** Names from the top down, such as "Work / Bank". Empty for the root. */
fun Vault.pathOf(folderId: UUID): String =
    generateSequence(folder(folderId)) { parentOf(it.uuid) }.takeWhile { it.uuid != root.uuid }.map { it.name }.toList().asReversed().joinToString(" / ")

/** Asks for a folder outside the recycle bin. [moving] is a folder that cannot go into itself. */
@Composable
fun MoveDialog(vault: Vault, current: UUID?, moving: UUID?, onPick: (UUID) -> Unit, onDismiss: () -> Unit) {
    val top = stringResource(R.string.top_folder)
    val choices = remember(vault, moving) {
        buildList {
            fun visit(folder: Group) {
                if (folder.uuid == vault.recycleBinId || folder.uuid == moving) return
                add(folder.uuid to vault.pathOf(folder.uuid).ifEmpty { top })
                folder.groups.forEach(::visit)
            }
            visit(vault.root)
        }
    }
    ChoiceDialog(stringResource(R.string.move_to), choices, current, onPick, onDismiss)
}
