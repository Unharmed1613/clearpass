package eu.clearpass.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID

/** Names a screen. Only ids, never anything from the vault. */
sealed interface Screen {
    /** [id] null: the root. */
    data class Folder(val id: UUID?) : Screen
    data class Entry(val id: UUID) : Screen
    data class History(val entryId: UUID) : Screen
    data object EditEntry : Screen
    data object RecycleBin : Screen
    data object Generator : Screen
    data object Settings : Screen
    data object ChangePassword : Screen
    data object Backups : Screen
    data object Autofill : Screen
    data object Import : Screen
    data object Info : Screen
}

/** The way through the screens. The root folder is always at the bottom. */
class Navigator {
    private val root = Screen.Folder(null)
    private var stack by mutableStateOf(listOf<Screen>(root))

    val current: Screen get() = stack.last()

    fun open(screen: Screen) {
        if (screen != current) stack = stack + screen
    }

    /** False if there is nowhere to go back to. */
    fun back(): Boolean {
        if (stack.size == 1) return false
        stack = stack.dropLast(1)
        return true
    }

    /** Leaves screens whose entry or folder is gone, for example after a merge. */
    fun keepOnly(exists: (Screen) -> Boolean) {
        val kept = stack.filter { it == root || exists(it) }
        if (kept != stack) stack = kept
    }

    fun reset() {
        stack = listOf(root)
    }
}
