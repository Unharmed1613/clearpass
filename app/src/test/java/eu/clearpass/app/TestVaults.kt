package eu.clearpass.app

import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.TimeData
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import java.time.Instant
import java.util.UUID
import okio.ByteString.Companion.toByteString

/** Vaults with made-up passwords only. */
object TestVaults {
    const val PASSWORD = "nur-ein-Test-Passwort"
    val credentials get() = VaultCodec.credentials(PASSWORD)

    /** As cheap as Argon2 allows, so that tests are quick. */
    val fastKdf = KdfParameters.Argon2(
        KdfParameters.Argon2.Variant.Argon2id, ByteArray(32) { 1 }.toByteString(),
        parallelism = 1u, memory = 64uL * 1024uL, iterations = 1uL, version = 0x13u, secretKey = null, associatedData = null,
    )

    fun bytes(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/vaults/$name.kdbx")) { name }.use { it.readBytes() }

    fun open(name: String): Vault = VaultCodec.decode(bytes(name), credentials)

    fun empty(password: String = PASSWORD): Vault = VaultCodec.create("Test", VaultCodec.credentials(password), fastKdf)

    fun reopen(vault: Vault): Vault = VaultCodec.decode(VaultCodec.encode(vault), vault.credentials)
}

fun Vault.allEntries(): List<Entry> = root.allEntries()

private fun Group.allEntries(): List<Entry> = entries + groups.flatMap { it.allEntries() }

fun Vault.allFolders(): List<Group> = root.allFolders()

private fun Group.allFolders(): List<Group> = listOf(this) + groups.flatMap { it.allFolders() }

fun Vault.entryTitled(title: String): Entry = allEntries().first { it.fields.title?.content == title }

val Entry.title get() = fields.title?.content
val Entry.secret get() = fields.password?.content

/**
 * Everything a vault holds as readable lines, independent of the order and of how values are masked in memory.
 * Two vaults with the same lines hold the same data.
 */
fun Vault.dump(): List<String> = buildList {
    val meta = db.content.meta
    add("meta ${meta.name}|${meta.nameChanged.s}|${meta.description}|${meta.descriptionChanged.s}|${meta.defaultUser}|${meta.defaultUserChanged.s}")
    add("settings ${meta.settingsChanged.s}|${meta.maintenanceHistoryDays}|${meta.color}|${meta.historyMaxItems}|${meta.historyMaxSize}|${meta.memoryProtection.sorted()}")
    add("key ${meta.masterKeyChanged.s}|${meta.masterKeyChangeRec}|${meta.masterKeyChangeForce}")
    add("bin ${meta.recycleBinEnabled}|${meta.recycleBinUuid}|${meta.recycleBinChanged.s}")
    add("templates ${meta.entryTemplatesGroup}|${meta.entryTemplatesGroupChanged.s}")
    meta.customData.forEach { (k, v) -> add("customData $k=${v.value}|${v.lastModified.s}") }
    meta.customIcons.forEach { (k, v) -> add("icon $k ${v.name} ${v.data.toByteString().sha256().hex()}|${v.lastModified.s}") }
    db.binaries.values.forEach { add("binary ${it.getContent().toByteString().sha256().hex()}") }
    db.content.deletedObjects.forEach { add("deleted ${it.id}|${it.deletionTime.s}") }
    fun visit(folder: Group, parent: UUID?) {
        add(
            "folder ${folder.uuid} in $parent|${folder.name}|${folder.notes}|${folder.icon}|${folder.customIconUuid}|${folder.times.s}|" +
                "${folder.previousParentGroup}|${folder.tags}|${folder.enableAutoType}|${folder.enableSearching}|" +
                "${folder.defaultAutoTypeSequence.orEmpty()}|${folder.customData.map { "${it.key}=${it.value.value}" }.sorted()}",
        )
        folder.entries.forEach { entry ->
            add("entry ${entry.uuid} in ${folder.uuid}|${entry.describe()}")
            entry.history.forEachIndexed { i, old -> add("history ${entry.uuid} $i|${old.describe()}") }
        }
        folder.groups.forEach { visit(it, folder.uuid) }
    }
    visit(root, null)
}.sorted()

fun Entry.describe(): String = listOf(
    fields.map { (k, v) -> "$k=${v.content}(${v.javaClass.simpleName})" }.sorted(),
    times.s, icon, customIconUuid, foregroundColor.orEmpty(), backgroundColor.orEmpty(), overrideUrl, tags, qualityCheck, previousParentGroup,
    binaries.map { "${it.name}:${it.hash.hex()}" },
    customData.map { "${it.key}=${it.value.value}|${it.value.lastModified.s}" }.sorted(),
    autoType?.let { "${it.enabled}${it.obfuscation}${it.defaultSequence.orEmpty()}${it.items}" },
).joinToString("|")

private val Instant?.s get() = this?.epochSecond

private val TimeData?.s
    get() = this?.run {
        "${creationTime.s},${lastModificationTime.s},${locationChanged.s},${expiryTime.s},$expires,$usageCount"
    }
