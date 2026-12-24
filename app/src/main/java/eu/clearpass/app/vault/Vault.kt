package eu.clearpass.app.vault

import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import java.util.UUID

/**
 * An opened vault. It never changes: every edit returns a new one.
 *
 * [unknownElements] names data in the file that saving would drop, for example `Entry/SomeElement`.
 * [origin] is the opened or saved state this vault was edited from, null if it is such a state itself.
 */
class Vault private constructor(
    internal val db: KeePassDatabase,
    val unknownElements: Set<String>,
    private val origin: Vault?,
) {
    internal constructor(db: KeePassDatabase, unknownElements: Set<String> = emptySet()) : this(db, unknownElements, null)

    private class Placed<T>(val item: T, val parent: Group?)

    private val entries: Map<UUID, Placed<Entry>>
    private val folders: Map<UUID, Placed<Group>>

    init {
        val entries = HashMap<UUID, Placed<Entry>>()
        val folders = HashMap<UUID, Placed<Group>>()
        fun visit(folder: Group, parent: Group?) {
            folders[folder.uuid] = Placed(folder, parent)
            folder.entries.forEach { entries[it.uuid] = Placed(it, folder) }
            folder.groups.forEach { visit(it, folder) }
        }
        visit(db.content.group, null)
        this.entries = entries
        this.folders = folders
    }

    val root: Group get() = db.content.group

    /** Null if the recycle bin is switched off or was not created yet. */
    val recycleBinId: UUID?
        get() = db.content.meta.recycleBinUuid?.takeIf { db.content.meta.recycleBinEnabled && it in folders && it != root.uuid }

    val credentials: Credentials get() = db.credentials

    /** Finds an entry anywhere, also in the recycle bin. */
    fun entry(id: UUID): Entry? = entries[id]?.item

    fun folder(id: UUID): Group? = folders[id]?.item

    fun folderOf(entryId: UUID): Group? = entries[entryId]?.parent

    internal fun parentOf(folderId: UUID): Group? = folders[folderId]?.parent

    /** For entries and folders; the recycle bin counts as being inside itself. */
    fun isInRecycleBin(id: UUID): Boolean {
        val bin = recycleBinId ?: return false
        return isInside(entries[id]?.parent?.uuid ?: id, bin)
    }

    /** Whether [folderId] is [ancestorId] or lies anywhere below it. */
    internal fun isInside(folderId: UUID, ancestorId: UUID): Boolean =
        generateSequence(folder(folderId)) { parentOf(it.uuid) }.any { it.uuid == ancestorId }

    /** The opened or saved state this vault was edited from. */
    internal val state: Vault get() = origin ?: this

    /** An edited version of this vault. */
    internal fun with(db: KeePassDatabase): Vault = Vault(db, unknownElements, state)

    /** The same vault without the warning about [unknownElements]. */
    internal fun withoutWarning(): Vault = Vault(db, emptySet(), state)

    /** The same content as a state of its own, from which further edits start. */
    internal fun asState(unknownElements: Set<String> = this.unknownElements): Vault = Vault(db, unknownElements, null)
}
