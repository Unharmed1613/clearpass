package eu.clearpass.app.vault

import app.keemobile.kotpass.models.AutoTypeItem
import app.keemobile.kotpass.models.DatabaseContent
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.EntryFields
import app.keemobile.kotpass.models.EntryValue
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.Meta
import app.keemobile.kotpass.models.XmlContext
import app.keemobile.kotpass.xml.DefaultXmlContentParser
import app.keemobile.kotpass.xml.XmlContentParser
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.util.UUID
import javax.xml.parsers.SAXParserFactory
import okio.ByteString.Companion.decodeBase64
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

/**
 * Reads vault content like kotpass does and makes up for its gaps:
 * - [found] names the elements that kotpass skips and would therefore drop when saving, as `Parent/Element`. Never values.
 * - Unprotected fields, folder names and folder notes keep the spaces at their edges. kotpass trims them, even in passwords.
 * - Auto-type associations without a sequence stay. kotpass drops them.
 * - Files whose attachments kotpass would mix up are refused with [UnsupportedContentException].
 */
internal class VaultXmlParser : XmlContentParser by DefaultXmlContentParser {
    var found: Set<String> = emptySet()
        private set

    override fun unmarshalContent(source: InputStream, contextBlock: (Meta) -> XmlContext.Decode): DatabaseContent =
        unmarshalContent(source.readBytes(), contextBlock)

    override fun unmarshalContent(xmlData: ByteArray, contextBlock: (Meta) -> XmlContext.Decode): DatabaseContent {
        val scan = Scan()
        SAXParserFactory.newInstance().newSAXParser().parse(xmlData.inputStream(), scan)
        found = scan.found
        if (scan.hasProtectedAttachments) throw UnsupportedContentException()
        val content = DefaultXmlContentParser.unmarshalContent(xmlData) { meta ->
            // kotpass keeps equal attachments once, but entries name them by position.
            contextBlock(meta).also { if (scan.highestAttachment >= it.binaries.size) throw UnsupportedContentException() }
        }
        return content.copy(group = content.group.restore(scan))
    }
}

internal class UnsupportedContentException : Exception()

/** Which version of which entry; [history] is -1 for the current one. */
private data class VersionKey(val entry: UUID, val history: Int)

private fun Group.restore(scan: Scan): Group = copy(
    name = scan.folderNames[uuid] ?: name,
    notes = scan.folderNotes[uuid] ?: notes,
    entries = entries.map { entry ->
        entry.restore(scan.versions[VersionKey(entry.uuid, -1)]).copy(
            history = entry.history.mapIndexed { i, old -> old.restore(scan.versions[VersionKey(entry.uuid, i)]) },
        )
    },
    groups = groups.map { it.restore(scan) },
)

private fun Entry.restore(version: ScannedVersion?): Entry = if (version == null) this else copy(
    fields = EntryFields(fields + version.untrimmed.mapValues { EntryValue.Plain(it.value) }),
    autoType = autoType?.copy(items = version.autoType),
)

private class ScannedVersion(val historyIndex: Int) {
    var id: UUID? = null
    var historyCount = 0
    val untrimmed = HashMap<String, String>()
    val autoType = mutableListOf<AutoTypeItem>()
}

private class Scan : DefaultHandler() {
    val found = sortedSetOf<String>()
    val versions = HashMap<VersionKey, ScannedVersion>()
    val folderNames = HashMap<UUID, String>()
    val folderNotes = HashMap<UUID, String>()
    var hasProtectedAttachments = false
        private set
    var highestAttachment = -1
        private set

    private val ambiguous = HashSet<VersionKey>()
    private val folders = ArrayDeque<UUID?>()
    private val path = ArrayDeque<String>()
    private val entries = ArrayDeque<ScannedVersion>()
    private val text = StringBuilder()
    private var skippedDepth = 0
    private var key = ""
    private var value = ""
    private var isProtected = false
    private var window = ""
    private var sequence = ""

    override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
        val name = qName.orEmpty().ifEmpty { localName.orEmpty() }
        text.setLength(0)
        val known = if (path.isEmpty()) name == "KeePassFile" else name in KNOWN[path.last()].orEmpty()
        if (skippedDepth > 0 || !known) {
            // Only the topmost unknown element is reported, everything below it goes with it.
            if (skippedDepth == 0) found += "${path.lastOrNull().orEmpty()}/$name"
            skippedDepth++
            return
        }
        when (name) {
            "Group" -> folders += null
            "Association" -> { window = ""; sequence = "" }
            "Item" -> { key = ""; value = "" }
            "Binary" -> if (path.last() == "Binaries" && PROTECTED.any { attributes.getValue(it).toBoolean() }) hasProtectedAttachments = true
            "Entry" -> entries += ScannedVersion(if (path.last() == "History") entries.last().historyCount++ else -1)
            "String" -> { key = ""; value = ""; isProtected = false }
            "Value" -> {
                isProtected = PROTECTED.any { attributes.getValue(it).toBoolean() }
                attributes.getValue("Ref")?.toIntOrNull()?.let { highestAttachment = maxOf(highestAttachment, it) }
            }
        }
        path += name
    }

    override fun characters(ch: CharArray, start: Int, length: Int) {
        text.append(ch, start, length)
    }

    override fun endElement(uri: String?, localName: String?, qName: String?) {
        if (skippedDepth > 0) {
            skippedDepth--
            return
        }
        val name = path.removeLast()
        val parent = path.lastOrNull()
        when {
            name == "UUID" && parent == "Entry" -> entries.last().id = uuid(text.toString())
            name == "UUID" && parent == "Group" -> folders[folders.lastIndex] = uuid(text.toString())
            name == "Name" && parent == "Group" -> folders.last()?.let { folderNames[it] = text.toString() }
            name == "Notes" && parent == "Group" -> folders.last()?.let { folderNotes[it] = text.toString() }
            name == "Group" -> folders.removeLast()
            name == "Window" -> window = text.toString().trim()
            name == "KeystrokeSequence" -> sequence = text.toString().trim()
            name == "Association" -> if (window.isEmpty()) found += "Association/Window" else entries.last().autoType += AutoTypeItem(window, sequence)
            parent == "Item" && name == "Key" -> key = text.toString()
            parent == "Item" && name == "Value" -> value = text.toString()
            name == "Item" -> if (key.isNotBlank() && value.isEmpty()) found += "Item/Value"
            parent == "String" && name == "Key" -> key = text.toString().trim()
            parent == "String" && name == "Value" -> value = text.toString()
            name == "String" -> if (!isProtected && value != value.trim() && key.isNotEmpty()) entries.last().untrimmed[key] = value
            name == "Entry" -> {
                val entry = entries.removeLast()
                // A historic version belongs to the entry around it.
                val id = if (entry.historyIndex >= 0) entries.last().id else entry.id
                if (id != null) add(VersionKey(id, entry.historyIndex), entry)
            }
        }
        text.setLength(0)
    }

    /** If a damaged file uses an id twice, it is unclear which entry is meant. Then leave both as kotpass reads them. */
    private fun add(key: VersionKey, version: ScannedVersion) {
        if (key in ambiguous || versions.put(key, version) != null) {
            versions.remove(key)
            ambiguous += key
            found += "Entry/UUID"
        }
    }

    /** Never loads anything from outside the file. */
    override fun resolveEntity(publicId: String?, systemId: String?) = InputSource(StringReader(""))

    private fun uuid(base64: String): UUID? = base64.trim().decodeBase64()?.takeIf { it.size == 16 }
        ?.let { ByteBuffer.wrap(it.toByteArray()) }?.let { UUID(it.long, it.long) }
}

private val PROTECTED = listOf("Protected", "ProtectInMemory")

/**
 * The elements of KDBX 3.1 to 4.1 that kotpass 0.13.0 reads and writes back, by parent element.
 * Check this list whenever kotpass is updated.
 */
private val KNOWN: Map<String, Set<String>> = mapOf(
    "KeePassFile" to setOf("Meta", "Root"),
    "Meta" to setOf(
        "Generator", "HeaderHash", "SettingsChanged", "DatabaseName", "DatabaseNameChanged", "DatabaseDescription",
        "DatabaseDescriptionChanged", "DefaultUserName", "DefaultUserNameChanged", "MaintenanceHistoryDays", "Color",
        "MasterKeyChanged", "MasterKeyChangeRec", "MasterKeyChangeForce", "MemoryProtection", "CustomIcons",
        "RecycleBinEnabled", "RecycleBinUUID", "RecycleBinChanged", "EntryTemplatesGroup", "EntryTemplatesGroupChanged",
        "HistoryMaxItems", "HistoryMaxSize", "LastSelectedGroup", "LastTopVisibleGroup", "Binaries", "CustomData",
    ),
    "MemoryProtection" to setOf("ProtectTitle", "ProtectUserName", "ProtectPassword", "ProtectURL", "ProtectNotes"),
    "CustomIcons" to setOf("Icon"),
    "Icon" to setOf("UUID", "Data", "Name", "LastModificationTime"),
    "Binaries" to setOf("Binary"),
    "CustomData" to setOf("Item"),
    "Item" to setOf("Key", "Value", "LastModificationTime"),
    "Root" to setOf("Group", "DeletedObjects"),
    "DeletedObjects" to setOf("DeletedObject"),
    "DeletedObject" to setOf("UUID", "DeletionTime"),
    "Group" to setOf(
        "UUID", "Name", "Notes", "IconID", "CustomIconUUID", "Times", "IsExpanded", "DefaultAutoTypeSequence", "EnableAutoType",
        "EnableSearching", "LastTopVisibleEntry", "PreviousParentGroup", "Tags", "CustomData", "Group", "Entry",
    ),
    "Times" to setOf(
        "CreationTime", "LastModificationTime", "LastAccessTime", "ExpiryTime", "Expires", "UsageCount", "LocationChanged",
    ),
    "Entry" to setOf(
        "UUID", "IconID", "CustomIconUUID", "ForegroundColor", "BackgroundColor", "OverrideURL", "Tags", "QualityCheck",
        "PreviousParentGroup", "Times", "String", "Binary", "CustomData", "AutoType", "History",
    ),
    "String" to setOf("Key", "Value"),
    "Binary" to setOf("Key", "Value"),
    "AutoType" to setOf("Enabled", "DataTransferObfuscation", "DefaultSequence", "Association"),
    "Association" to setOf("Window", "KeystrokeSequence"),
    "History" to setOf("Entry"),
)
