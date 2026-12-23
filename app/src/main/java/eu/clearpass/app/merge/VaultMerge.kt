package eu.clearpass.app.merge

import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.header.DatabaseHeader
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.database.modifiers.modifyBinaries
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.BinaryData
import app.keemobile.kotpass.models.CustomDataValue
import app.keemobile.kotpass.models.DeletedObject
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.Meta
import eu.clearpass.app.vault.Vault
import java.time.Instant
import java.util.UUID
import okio.ByteString

enum class NoticeKind {
    /** Both sides edited the entry. The older version is in the history. */
    EDITED_ON_BOTH,

    /** One side permanently deleted the entry, the other changed it. It stays. */
    KEPT_DESPITE_DELETION,

    /** The file lacked a version that was already saved in it, so it came back from the copy on the device. */
    RESTORED_FROM_DEVICE,
}

data class MergeNotice(val kind: NoticeKind, val entryId: UUID, val title: String) {
    /** The title is vault data and must not show up in a log. */
    override fun toString() = "MergeNotice($kind)"
}

data class MergeResult(val vault: Vault, val notices: List<MergeNotice>)

/**
 * Combines two versions of the same vault, entry by entry. Rules and reasons: docs/adr/0003.
 *
 * [base] is the last state both sides shared, null if unknown. It tells who changed something. Without it only the
 * times decide, and a deleted entry comes back if the other side still has it.
 */
fun mergeVaults(local: Vault, remote: Vault, base: Vault?): MergeResult {
    // KDBX 3.1 keeps attachments compressed and names them by the compressed bytes. Compare them in one form.
    val mixed = local.db.header.version.major != remote.db.header.version.major
    fun prepare(vault: Vault) = if (mixed) vault.withPlainBinaries() else vault
    return Merge(prepare(local), prepare(remote), base?.let(::prepare)).run()
}

/**
 * The entries of [earlier] whose version is nowhere in this vault, although nobody deleted them. Happens if a cloud folder
 * goes back to an older file. An entry with a full history does not count, its old versions may have been trimmed.
 */
internal fun Vault.entriesMissingFrom(earlier: Vault): List<UUID> {
    val tombstones = db.content.deletedObjects.map { it.id }.toSet()
    val limit = db.content.meta.historyMaxItems
    fun visit(folder: Group): List<UUID> = folder.groups.flatMap(::visit) + folder.entries.filter { old ->
        val entry = entry(old.uuid) ?: return@filter old.uuid !in tombstones
        val version = old.version()
        val trimmed = limit >= 0 && entry.history.size >= limit && entry.version().modified > version.modified
        !trimmed && entry.version() != version && entry.history.none { it.version() == version }
    }.map { it.uuid }
    return visit(earlier.root)
}

/** Where an entry or folder is. */
private data class Place(val parent: UUID, val changed: Long, val changedAt: Instant?, val previous: UUID?) {
    fun same(other: Place) = parent == other.parent && changed == other.changed
}

private class Placed<T>(val item: T, val place: Place)

/** One vault as flat tables. Every id is unique and the root has the id [rootId] on all sides. */
private class Side(val vault: Vault, private val rootId: UUID) {
    val entries = LinkedHashMap<UUID, Placed<Entry>>()
    val folders = LinkedHashMap<UUID, Placed<Group>>()
    val tombstones: Map<UUID, Instant> = vault.db.content.deletedObjects.groupBy({ it.id }, { it.deletionTime }).mapValues { it.value.max() }
    val meta: Meta = vault.db.content.meta
    val bin: UUID? = vault.recycleBinId

    init {
        fun visit(folder: Group, id: UUID) {
            for (entry in folder.entries) {
                val entryId = free(entry.uuid, entries.keys)
                val item = if (entryId == entry.uuid) entry else entry.copy(uuid = entryId, history = entry.history.map { it.copy(uuid = entryId) })
                entries[entryId] = Placed(item, place(id, entry.times?.locationChanged, entry.previousParentGroup))
            }
            for (child in folder.groups) {
                val childId = free(child.uuid, folders.keys + rootId)
                folders[childId] = Placed(child.copy(uuid = childId), place(id, child.times?.locationChanged, child.previousParentGroup))
                visit(child, childId)
            }
        }
        visit(vault.root, rootId)
    }

    private fun place(parent: UUID, changed: Instant?, previous: UUID?) =
        Place(parent, changed.seconds, changed, if (previous == vault.root.uuid) rootId else previous)

    /** A damaged file can use an id twice. The second one gets a new id, always the same, so that nothing is dropped. */
    private fun free(id: UUID, taken: Set<UUID>): UUID =
        generateSequence(id) { UUID.nameUUIDFromBytes("$it duplicate".toByteArray()) }.first { it !in taken }

    fun isInBin(entry: Placed<Entry>): Boolean {
        val bin = bin ?: return false
        return generateSequence(entry.place.parent) { folders[it]?.place?.parent }.any { it == bin }
    }
}

private class Merge(localVault: Vault, remoteVault: Vault, baseVault: Vault?) {
    private val rootId = localVault.root.uuid
    private val local = Side(localVault, rootId)
    private val remote = Side(remoteVault, rootId)
    private val base = baseVault?.let { Side(it, rootId) }

    private val notices = mutableListOf<MergeNotice>()
    private val entries = LinkedHashMap<UUID, Placed<Entry>>()
    private val folders = LinkedHashMap<UUID, Placed<Group>>()

    fun run(): MergeResult {
        for (id in local.entries.keys + remote.entries.keys) mergeEntry(id)?.let { entries[id] = it }
        for (id in local.folders.keys + remote.folders.keys) folders[id] = mergeFolder(id)
        val (binSide, bin) = mergeBins()
        untangleFolders()
        removeDeletedFolders(bin)

        val owner = keyOwner()
        val other = if (owner === local) remote else local
        val root = build(mergeRoot())
        val tombstones = mergeTombstones()
        val meta = mergeMeta(owner, binSide, bin)
        val db = owner.vault.db.modifyContent { copy(meta = meta, group = root, deletedObjects = tombstones) }
        val used = HashSet<ByteString>()
        for (entry in entries.values) for (version in entry.item.history + entry.item) version.binaries.mapTo(used) { it.hash }
        // The older format keeps attachments in the settings, which can come from the other side. So set them in any case.
        val binaries = owner.vault.db.binaries + other.vault.db.binaries.filterKeys { it in used && it !in owner.vault.db.binaries }
        val result = db.modifyBinaries { binaries }
        return MergeResult(Vault(result, local.vault.unknownElements + remote.vault.unknownElements), notices)
    }

    // Entries

    private fun mergeEntry(id: UUID): Placed<Entry>? {
        val mine = local.entries[id]
        val theirs = remote.entries[id]
        val old = base?.entries?.get(id)
        if (mine == null) return keepUnlessDeleted(checkNotNull(theirs), old, side = remote, other = local)
        if (theirs == null) return keepUnlessDeleted(mine, old, side = local, other = remote)

        val place = pick(mine.place, theirs.place, old?.place, Place::same) { it.changed }
        val myVersion = mine.item.version()
        val theirVersion = theirs.item.version()
        if (myVersion == theirVersion) return Placed(mine.item.withMissing(theirs.item.history), place)

        val oldVersion = old?.item?.version()
        val theyBuiltOnMine = theirs.item.history.any { it.version() == myVersion }
        val iBuiltOnTheirs = mine.item.history.any { it.version() == theirVersion }
        val oneSided = oldVersion != null && (myVersion == oldVersion || theirVersion == oldVersion)
        // The history comes first: a cloud folder can go back to an older file, and that must not look like an edit.
        val iWin = when {
            theyBuiltOnMine != iBuiltOnTheirs -> iBuiltOnTheirs
            oneSided -> theirVersion == oldVersion
            else -> myVersion.modified >= theirVersion.modified
        }
        val winner = if (iWin) mine.item else theirs.item
        val loser = if (iWin) theirs.item else mine.item
        if (!oneSided && !theyBuiltOnMine && !iBuiltOnTheirs) notice(NoticeKind.EDITED_ON_BOTH, winner)
        return Placed(winner.withMissing(loser.history + loser.copy(history = emptyList())), place)
    }

    /** For an entry that only [side] has. */
    private fun keepUnlessDeleted(entry: Placed<Entry>, old: Placed<Entry>?, side: Side, other: Side): Placed<Entry>? {
        if (entry.item.uuid !in other.tombstones) return entry
        val edited = old == null || entry.item.version() != old.item.version() || entry.item.history.size != old.item.history.size
        // Moving it to the recycle bin is no reason to keep it, taking it out or filing it elsewhere is. The state of the
        // folders above does not count for filing: a merge can change it, and merging again must not decide differently.
        val filed = old != null && !entry.place.same(old.place) && entry.place.parent != side.bin
        val restored = old != null && checkNotNull(base).isInBin(old) && !side.isInBin(entry)
        if (!edited && !filed && !restored) return null
        notice(NoticeKind.KEPT_DESPITE_DELETION, entry.item)
        return entry
    }

    private fun notice(kind: NoticeKind, entry: Entry) {
        notices += MergeNotice(kind, entry.uuid, entry.fields.title?.content.orEmpty())
    }

    /** Adds the versions that are not in the history yet. May exceed the limit of the vault, the next edit trims it. */
    private fun Entry.withMissing(versions: List<Entry>): Entry {
        val known = history.mapTo(HashSet()) { it.version() }
        known += version()
        val missing = versions.filter { known.add(it.version()) }
        return if (missing.isEmpty()) this else copy(history = (history + missing).sortedBy { it.times?.lastModificationTime.seconds })
    }

    // Folders

    private fun mergeFolder(id: UUID): Placed<Group> {
        val mine = local.folders[id]
        val theirs = remote.folders[id]
        if (mine == null || theirs == null) return checkNotNull(mine ?: theirs)
        val old = base?.folders?.get(id)
        return Placed(
            pick(mine.item, theirs.item, old?.item, ::sameFolder) { it.times?.lastModificationTime.seconds },
            pick(mine.place, theirs.place, old?.place, Place::same) { it.changed },
        )
    }

    private fun mergeRoot(): Group =
        pick(local.vault.root, remote.vault.root, base?.vault?.root, ::sameFolder) { it.times?.lastModificationTime.seconds }.copy(uuid = rootId)

    /** Returns the side whose recycle bin settings apply, and the bin. If each side made its own bin, they become one. */
    private fun mergeBins(): Pair<Side, UUID?> {
        val mine = local.bin
        val theirs = remote.bin
        if (mine == null && theirs != null) return remote to theirs
        val side = pick(local, remote, base, { a, b -> a.meta.recycleBinUuid == b.meta.recycleBinUuid && a.meta.recycleBinChanged.seconds == b.meta.recycleBinChanged.seconds }) {
            it.meta.recycleBinChanged.seconds
        }
        if (mine == null || theirs == null || mine == theirs) return (if (mine != null) local else side) to mine
        val (bin, extra) = if (side === remote) theirs to mine else mine to theirs
        // If the winning side has the other one as a normal folder, it stays one.
        if (extra !in side.folders) {
            folders.remove(extra)
            fun <T> Placed<T>.redirect() = if (place.parent == extra) Placed(item, place.copy(parent = bin)) else this
            entries.replaceAll { _, entry -> entry.redirect() }
            folders.replaceAll { _, folder -> folder.redirect() }
        }
        return side to bin
    }

    /** Both sides may have moved folders so that they contain each other. Then the local places apply. */
    private fun untangleFolders() {
        val reset = HashSet<UUID>()
        fun parentOf(id: UUID) = folders[id]?.place?.parent
        for (start in folders.keys.toList()) {
            while (true) {
                val path = LinkedHashSet<UUID>()
                var id: UUID? = start
                while (id != null && path.add(id)) id = parentOf(id)
                if (id == null) break
                for (member in path.dropWhile { it != id }) {
                    val folder = checkNotNull(folders[member])
                    val myPlace = local.folders[member]?.place?.takeIf { reset.add(member) && (it.parent == rootId || it.parent in folders) }
                    folders[member] = Placed(folder.item, myPlace ?: folder.place.copy(parent = rootId))
                }
            }
        }
        fun <T> Placed<T>.reachable() = if (place.parent == rootId || place.parent in folders) this else Placed(item, place.copy(parent = rootId))
        folders.replaceAll { _, folder -> folder.reachable() }
        entries.replaceAll { _, entry -> entry.reachable() }
    }

    /** A folder that one side deleted stays only if something is still in it. */
    private fun removeDeletedFolders(bin: UUID?) {
        fun deletedBy(other: Side, id: UUID) = id !in other.folders && id in other.tombstones
        val candidates = folders.keys.filterTo(HashSet()) { it != bin && (deletedBy(local, it) || deletedBy(remote, it)) }
        do {
            val used = (entries.values.map { it.place.parent } + folders.values.map { it.place.parent }).toSet()
            val empty = candidates.filter { it !in used }
            folders.keys.removeAll(empty.toSet())
            candidates.removeAll(empty.toSet())
        } while (empty.isNotEmpty())
    }

    private fun build(root: Group): Group {
        val entriesIn = entries.values.groupBy({ it.place.parent }) { (it.item.copy(times = it.item.times?.copy(locationChanged = it.place.changedAt), previousParentGroup = it.place.previous)) }
        val foldersIn = folders.values.groupBy { it.place.parent }
        fun fill(folder: Group): Group = folder.copy(
            entries = entriesIn[folder.uuid].orEmpty(),
            groups = foldersIn[folder.uuid].orEmpty().map {
                fill(it.item.copy(times = it.item.times?.copy(locationChanged = it.place.changedAt), previousParentGroup = it.place.previous))
            },
        )
        return fill(root)
    }

    // The vault itself

    private fun mergeTombstones(): List<DeletedObject> = (local.tombstones.keys + remote.tombstones.keys)
        .filter { it !in entries && it !in folders && it != rootId }
        .map { DeletedObject(it, listOfNotNull(local.tombstones[it], remote.tombstones[it]).max()) }

    /** The side whose master password and encryption apply: the one that changed them, if unclear the file. */
    private fun keyOwner(): Side = pick(remote, local, base, ::sameKey) { it.meta.masterKeyChanged.seconds }

    private fun mergeMeta(owner: Side, binSide: Side, bin: UUID?): Meta {
        fun side(changed: Meta.() -> Instant?, value: Meta.() -> Any?): Meta =
            pick(local.meta, remote.meta, base?.meta, { a, b -> a.value() == b.value() && a.changed().seconds == b.changed().seconds }) { it.changed().seconds }

        val name = side({ nameChanged }) { name }
        val description = side({ descriptionChanged }) { description }
        val user = side({ defaultUserChanged }) { defaultUser }
        val templates = side({ entryTemplatesGroupChanged }) { entryTemplatesGroup }
        val settings = side({ settingsChanged }) {
            listOf(maintenanceHistoryDays, color.orEmpty(), masterKeyChangeRec, masterKeyChangeForce, historyMaxItems, historyMaxSize, memoryProtection)
        }
        return local.meta.copy(
            name = name.name, nameChanged = name.nameChanged,
            description = description.description, descriptionChanged = description.descriptionChanged,
            defaultUser = user.defaultUser, defaultUserChanged = user.defaultUserChanged,
            entryTemplatesGroup = templates.entryTemplatesGroup, entryTemplatesGroupChanged = templates.entryTemplatesGroupChanged,
            settingsChanged = settings.settingsChanged, maintenanceHistoryDays = settings.maintenanceHistoryDays, color = settings.color,
            masterKeyChangeRec = settings.masterKeyChangeRec, masterKeyChangeForce = settings.masterKeyChangeForce,
            historyMaxItems = settings.historyMaxItems, historyMaxSize = settings.historyMaxSize, memoryProtection = settings.memoryProtection,
            masterKeyChanged = owner.meta.masterKeyChanged,
            recycleBinEnabled = bin != null || binSide.meta.recycleBinEnabled,
            recycleBinUuid = bin ?: binSide.meta.recycleBinUuid, recycleBinChanged = binSide.meta.recycleBinChanged,
            customIcons = union(local.meta.customIcons, remote.meta.customIcons, base?.meta?.customIcons) { it.lastModified },
            customData = union(local.meta.customData, remote.meta.customData, base?.meta?.customData) { it.lastModified },
        )
    }

    private fun <K, V> union(mine: Map<K, V>, theirs: Map<K, V>, old: Map<K, V>?, changed: (V) -> Instant?): Map<K, V> =
        (mine.keys + theirs.keys).associateWith { key ->
            val a = mine[key]
            val b = theirs[key]
            if (a != null && b != null) pick(a, b, old?.get(key), { x, y -> x == y }) { changed(it).seconds } else checkNotNull(a ?: b)
        }
}

/**
 * Picks the side that changed something since [old]. If both did, or [old] is unknown, the newer one, and
 * [mine] if they are equally new. Asking who changed it comes first, because the clock of a device can be wrong.
 */
private inline fun <T : Any> pick(mine: T, theirs: T, old: T?, same: (T, T) -> Boolean, time: (T) -> Long): T = when {
    same(mine, theirs) -> mine
    old != null && same(mine, old) -> theirs
    old != null && same(theirs, old) -> mine
    time(theirs) > time(mine) -> theirs
    else -> mine
}

/** Whole seconds, as KDBX stores them. Unknown times count as oldest. */
private val Instant?.seconds: Long get() = this?.epochSecond ?: Long.MIN_VALUE

/** Everything that makes up one version of an entry, in a form that can be compared across files. */
private data class Version(val modified: Long, val fields: Map<String, String>, val rest: List<Any?>) {
    override fun toString() = "Version"
}

private fun Entry.version() = Version(
    modified = times?.lastModificationTime.seconds,
    fields = fields.entries.associate { it.key to it.value.content },
    rest = listOf(
        icon, customIconUuid, foregroundColor.orEmpty(), backgroundColor.orEmpty(), overrideUrl, tags, binaries, autoType, customData.values(),
        qualityCheck, times?.expires, times?.expiryTime.seconds,
    ),
)

private fun Map<String, CustomDataValue>.values(): Map<String, String> = mapValues { it.value.value }

private fun sameFolder(a: Group, b: Group): Boolean = a.describe() == b.describe()

private fun Group.describe(): List<Any?> = listOf(
    times?.lastModificationTime.seconds, name, notes, icon, customIconUuid, tags, enableAutoType, enableSearching,
    defaultAutoTypeSequence.orEmpty(), customData.values(), times?.expires, times?.expiryTime.seconds,
)

private fun sameKey(a: Side, b: Side): Boolean =
    a.meta.masterKeyChanged.seconds == b.meta.masterKeyChanged.seconds && sameCredentials(a.vault.credentials, b.vault.credentials) &&
        a.vault.db.header.encryption() == b.vault.db.header.encryption()

private fun sameCredentials(a: Credentials, b: Credentials): Boolean =
    a.passphrase?.getHash().contentEquals(b.passphrase?.getHash()) && a.key?.getHash().contentEquals(b.key?.getHash())

/** Without the salts, which are new in every file. */
private fun DatabaseHeader.encryption(): List<Any?> = listOf(version.major, cipherId) + when (this) {
    is DatabaseHeader.Ver3x -> listOf(transformRounds)
    is DatabaseHeader.Ver4x -> when (val kdf = kdfParameters) {
        is KdfParameters.Aes -> listOf(kdf.rounds)
        is KdfParameters.Argon2 -> listOf(kdf.variant, kdf.parallelism, kdf.memory, kdf.iterations)
    }
}

private fun Vault.withPlainBinaries(): Vault {
    val plain = db.binaries.mapValues { (_, data) ->
        if (data is BinaryData.Compressed) BinaryData.Uncompressed(data.memoryProtection, data.getContent()) else data
    }
    if (plain.all { (hash, data) -> hash == data.hash }) return this
    fun Entry.renamed(): Entry = copy(
        binaries = binaries.map { it.copy(hash = plain[it.hash]?.hash ?: it.hash) }, history = history.map { it.renamed() },
    )
    fun Group.renamed(): Group = copy(entries = entries.map { it.renamed() }, groups = groups.map { it.renamed() })
    val renamed: KeePassDatabase = db.modifyContent { copy(group = group.renamed()) }
    return with(renamed.modifyBinaries { plain.values.associateByTo(LinkedHashMap()) { it.hash } })
}
