package eu.clearpass.app.vault

import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.DatabaseContent
import app.keemobile.kotpass.models.DeletedObject
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

// These functions do not use the ready-made ones of kotpass 0.13.0 for changing entries and groups: those take the
// time from the clock, reorder entries, forget earlier tombstones (removeGroup) and drop history after a year (cleanupHistory).

/** What the user can edit in an entry. */
data class EntryDraft(val title: String, val userName: String, val password: String, val url: String, val notes: String) {
    /** Contains the password, so it must never show up in a log. */
    override fun toString() = "EntryDraft"
}

fun Entry.toDraft() = EntryDraft(
    title = fields.title?.content.orEmpty(), userName = fields.userName?.content.orEmpty(),
    password = fields.password?.content.orEmpty(), url = fields.url?.content.orEmpty(), notes = fields.notes?.content.orEmpty(),
)

/** [more]: fields the user does not edit directly. */
fun Vault.addEntry(folderId: UUID, draft: EntryDraft, now: Instant, more: Map<String, String> = emptyMap()): Pair<Vault, UUID> {
    requireFolder(folderId)
    val entry = newEntry(draft, more, emptySet(), now)
    return changeRoot { it.updateFolder(folderId) { copy(entries = entries + entry) } } to entry.uuid
}

/** An entry that is in no folder yet. The fields named in [secret] are protected. */
internal fun Vault.newEntry(draft: EntryDraft, more: Map<String, String>, secret: Set<String>, now: Instant): Entry {
    val protected = db.content.meta.memoryProtection.map { it.toBasicField() }.toSet() + BasicField.Password
    val fields = draft.values().map { (field, text) -> field.key to if (field in protected) encrypted(text) else EntryValue.Plain(text.xmlSafe()) }
    val others = more.mapValues { (name, text) -> if (name in secret) encrypted(text) else EntryValue.Plain(text.xmlSafe()) }
    return Entry(uuid = UUID.randomUUID(), times = TimeData.create(now.inFile()), fields = EntryFields(fields.toMap() + others))
}

/** Puts an earlier password into the history of a new entry. The oldest has to come first. */
internal fun Entry.withOldPassword(password: String, until: Instant): Entry = copy(
    history = history + copy(history = emptyList(), times = TimeData.create(until.inFile()), fields = EntryFields(fields + (BasicField.Password.key to encrypted(password)))),
)

/** Adds each entry to the folder with this path from the top. Folders that are missing are created. */
internal fun Vault.addEntries(placed: List<Pair<List<String>, Entry>>, now: Instant): Vault {
    if (placed.isEmpty()) return this
    val bin = recycleBinId
    fun Group.with(items: List<Pair<List<String>, Entry>>): Group {
        val below = items.filter { it.first.isNotEmpty() }.groupBy({ it.first.first() }, { it.first.drop(1) to it.second }).toMutableMap()
        val changed = groups.map { folder -> if (folder.uuid == bin) folder else below.remove(folder.name)?.let { folder.with(it) } ?: folder }
        val added = below.map { (name, inside) -> Group(uuid = UUID.randomUUID(), name = name, times = TimeData.create(now.inFile())).with(inside) }
        return copy(entries = entries + items.filter { it.first.isEmpty() }.map { it.second }, groups = changed + added)
    }
    return changeRoot { it.with(placed) }
}

/** The replaced version goes into the history. An unchanged draft returns the same vault. */
fun Vault.editEntry(id: UUID, draft: EntryDraft, now: Instant): Vault {
    val old = requireEntry(id)
    if (old.toDraft() == draft) return this
    val current = old.toDraft().values()
    // Only touch what changed, so that nothing else is rewritten.
    val changes = draft.values().filter { (field, text) -> text != current[field] || old.fields[field] == null }.map { (field, text) ->
        val protect = field == BasicField.Password || old.fields[field] is EntryValue.Encrypted
        field.key to if (protect) encrypted(text) else EntryValue.Plain(text.xmlSafe())
    }
    return replaceEntry(old, old.copy(fields = old.fields + changes), now)
}

/** For fields other than those of an [EntryDraft]. Nothing to change returns the same vault. */
internal fun Vault.changeFields(id: UUID, remove: Set<String>, put: Map<String, String>, now: Instant): Vault {
    val old = requireEntry(id)
    if (old.fields.keys.none { it in remove } && put.all { (name, text) -> old.fields[name]?.content == text }) return this
    val fields = old.fields.filterKeys { it !in remove } + put.mapValues { EntryValue.Plain(it.value.xmlSafe()) }
    return replaceEntry(old, old.copy(fields = EntryFields(fields)), now)
}

/** Brings back an earlier version. The current one goes into the history, so this can be undone. */
fun Vault.restoreVersion(id: UUID, historyIndex: Int, now: Instant): Vault {
    val current = requireEntry(id)
    val version = requireNotNull(current.history.getOrNull(historyIndex)) { "No such version" }
    val times = current.times?.copy(expires = version.times?.expires ?: false, expiryTime = version.times?.expiryTime)
    return replaceEntry(current, version.copy(uuid = id, previousParentGroup = current.previousParentGroup, times = times), now)
}

fun Vault.moveEntry(id: UUID, folderId: UUID, now: Instant): Vault {
    val entry = requireEntry(id)
    requireFolder(folderId)
    val from = checkNotNull(folderOf(id)).uuid
    if (from == folderId) return this
    val moved = entry.copy(times = entry.times.movedAt(now), previousParentGroup = from)
    return changeRoot { root ->
        root.updateFolder(from) { copy(entries = entries.filter { it.uuid != id }) }
            .updateFolder(folderId) { copy(entries = entries + moved) }
    }
}

/** Creates the recycle bin if there is none, or switches it on. */
fun Vault.recycleEntry(id: UUID, now: Instant): Vault {
    requireEntry(id)
    if (isInRecycleBin(id)) return this
    val vault = withRecycleBin(now)
    return vault.moveEntry(id, checkNotNull(vault.recycleBinId), now)
}

/** Moves an entry from the recycle bin back to its previous folder, or to the root if that is gone. */
fun Vault.restoreEntry(id: UUID, now: Instant): Vault {
    val previous = requireEntry(id).previousParentGroup
    val target = previous?.takeIf { folder(it) != null && !isInRecycleBin(it) } ?: root.uuid
    return moveEntry(id, target, now)
}

fun Vault.deleteEntryForever(id: UUID, now: Instant): Vault {
    requireEntry(id)
    val folder = checkNotNull(folderOf(id)).uuid
    return changeRoot { it.updateFolder(folder) { copy(entries = entries.filter { entry -> entry.uuid != id }) } }
        .withTombstones(listOf(id), now)
}

fun Vault.addFolder(parentId: UUID, name: String, now: Instant): Pair<Vault, UUID> {
    requireFolder(parentId)
    val folder = Group(uuid = UUID.randomUUID(), name = name.xmlSafe(), times = TimeData.create(now.inFile()))
    return changeRoot { it.updateFolder(parentId) { copy(groups = groups + folder) } } to folder.uuid
}

fun Vault.renameFolder(id: UUID, name: String, now: Instant): Vault {
    if (requireFolder(id).name == name) return this
    return changeRoot { it.updateFolder(id) { copy(name = name.xmlSafe(), times = times.modifiedAt(now)) } }
}

fun Vault.moveFolder(id: UUID, parentId: UUID, now: Instant): Vault {
    val folder = requireFolder(id)
    requireFolder(parentId)
    val from = requireNotNull(parentOf(id)) { "The root cannot be moved" }.uuid
    require(!isInside(parentId, id)) { "A folder cannot be moved into itself" }
    if (from == parentId) return this
    val moved = folder.copy(times = folder.times.movedAt(now), previousParentGroup = from)
    return changeRoot { root ->
        root.updateFolder(from) { copy(groups = groups.filter { it.uuid != id }) }
            .updateFolder(parentId) { copy(groups = groups + moved) }
    }
}

/** Moves a folder with everything in it to the recycle bin. */
fun Vault.recycleFolder(id: UUID, now: Instant): Vault {
    requireFolder(id)
    require(id != root.uuid) { "The root cannot be deleted" }
    recycleBinId?.let { require(!isInside(it, id)) { "The recycle bin cannot be deleted" } }
    if (isInRecycleBin(id)) return this
    val vault = withRecycleBin(now)
    return vault.moveFolder(id, checkNotNull(vault.recycleBinId), now)
}

/** Permanently deletes everything in the recycle bin. The bin itself stays. */
fun Vault.emptyRecycleBin(now: Instant): Vault {
    val bin = recycleBinId?.let { folder(it) } ?: return this
    val ids = buildList { bin.traverse { if (it.uuid != bin.uuid) add(it.uuid) } }
    if (ids.isEmpty()) return this
    return changeRoot { it.updateFolder(bin.uuid) { copy(entries = emptyList(), groups = emptyList()) } }.withTombstones(ids, now)
}

/** Encrypts the vault with another master password from now on. The time is always later than the last change, whatever the clock says. */
internal fun Vault.withMasterPassword(masterPassword: String, now: Instant): Vault {
    val changed = maxOf(now.inFile(), db.content.meta.masterKeyChanged?.plusSeconds(1) ?: Instant.MIN)
    return withCredentials(VaultCodec.credentials(masterPassword)).changeContent { copy(meta = meta.copy(masterKeyChanged = changed)) }
}

internal fun Vault.withCredentials(credentials: Credentials): Vault = with(
    when (val db = db) {
        is KeePassDatabase.Ver3x -> db.copy(credentials = credentials)
        is KeePassDatabase.Ver4x -> db.copy(credentials = credentials)
    },
)

internal fun sameCredentials(a: Credentials, b: Credentials): Boolean =
    a.passphrase?.getHash().contentEquals(b.passphrase?.getHash()) && a.key?.getHash().contentEquals(b.key?.getHash())

private fun Vault.withRecycleBin(now: Instant): Vault {
    if (recycleBinId != null) return this
    val time = now.inFile()
    val meta = db.content.meta
    // A bin that was only switched off is used again.
    val existing = meta.recycleBinUuid?.takeIf { folder(it) != null && it != root.uuid }
    val bin = Group.createRecycleBin("Recycle Bin").copy(times = TimeData.create(time))
    val settingsChanged = if (meta.recycleBinEnabled) meta.settingsChanged else time
    return changeContent {
        copy(
            meta = meta.copy(
                recycleBinEnabled = true, recycleBinUuid = existing ?: bin.uuid,
                recycleBinChanged = if (existing != null) meta.recycleBinChanged else time, settingsChanged = settingsChanged,
            ),
            group = if (existing != null) group else group.copy(groups = group.groups + bin),
        )
    }
}

private fun Vault.replaceEntry(old: Entry, new: Entry, now: Instant): Vault {
    val history = old.history + old.copy(history = emptyList())
    val limit = db.content.meta.historyMaxItems
    val entry = new.copy(times = new.times.modifiedAt(now), history = if (limit >= 0) history.takeLast(limit) else history)
    return changeRoot { root ->
        root.updateFolder(checkNotNull(folderOf(old.uuid)).uuid) { copy(entries = entries.map { if (it.uuid == old.uuid) entry else it }) }
    }
}

private fun Vault.withTombstones(ids: Collection<UUID>, now: Instant): Vault = changeContent {
    copy(deletedObjects = deletedObjects.filter { it.id !in ids } + ids.map { DeletedObject(it, now.inFile()) })
}

private inline fun Vault.changeContent(crossinline block: DatabaseContent.() -> DatabaseContent): Vault = with(db.modifyContent { block() })

private inline fun Vault.changeRoot(crossinline block: (Group) -> Group): Vault = changeContent { copy(group = block(group)) }

private fun Group.updateFolder(id: UUID, block: Group.() -> Group): Group =
    if (uuid == id) block() else copy(groups = groups.map { it.updateFolder(id, block) })

private fun Vault.requireEntry(id: UUID): Entry = requireNotNull(entry(id)) { "No such entry" }

private fun Vault.requireFolder(id: UUID): Group = requireNotNull(folder(id)) { "No such folder" }

private fun EntryDraft.values() = mapOf(
    BasicField.Title to title, BasicField.UserName to userName, BasicField.Password to password,
    BasicField.Url to url, BasicField.Notes to notes,
)

private fun encrypted(text: String) = EntryValue.Encrypted(EncryptedValue.fromString(text))

/** KDBX stores whole seconds. */
private fun Instant.inFile(): Instant = truncatedTo(ChronoUnit.SECONDS)

private fun TimeData?.modifiedAt(now: Instant): TimeData =
    now.inFile().let { this?.copy(lastModificationTime = it, lastAccessTime = it) ?: TimeData.create(it) }

private fun TimeData?.movedAt(now: Instant): TimeData = now.inFile().let { this?.copy(locationChanged = it) ?: TimeData.create(it) }
