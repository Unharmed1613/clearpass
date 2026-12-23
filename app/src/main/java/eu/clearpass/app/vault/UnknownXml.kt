package eu.clearpass.app.vault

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
 * Reads vault content like kotpass does and makes up for two gaps:
 * - [found] names the elements that kotpass skips and would therefore drop when saving, as `Parent/Element`. Never values.
 * - Unprotected fields keep the spaces at their edges. kotpass trims them, even in passwords.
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
        val content = DefaultXmlContentParser.unmarshalContent(xmlData, contextBlock)
        return if (scan.untrimmed.isEmpty()) content else content.copy(group = content.group.restore(scan.untrimmed))
    }
}

/** Which version of which entry; [history] is -1 for the current one. */
private data class VersionKey(val entry: UUID, val history: Int)

private fun Group.restore(fields: Map<VersionKey, Map<String, String>>): Group = copy(
    entries = entries.map { entry ->
        entry.restore(fields[VersionKey(entry.uuid, -1)]).copy(
            history = entry.history.mapIndexed { i, old -> old.restore(fields[VersionKey(entry.uuid, i)]) },
        )
    },
    groups = groups.map { it.restore(fields) },
)

private fun Entry.restore(texts: Map<String, String>?): Entry =
    if (texts == null) this else copy(fields = EntryFields(fields + texts.mapValues { EntryValue.Plain(it.value) }))

private class Scan : DefaultHandler() {
    val found = sortedSetOf<String>()
    val untrimmed = HashMap<VersionKey, Map<String, String>>()

    private class OpenEntry(val historyIndex: Int) {
        var id: UUID? = null
        var historyCount = 0
        val fields = HashMap<String, String>()
    }

    private val path = ArrayDeque<String>()
    private val entries = ArrayDeque<OpenEntry>()
    private val text = StringBuilder()
    private var skippedDepth = 0
    private var key = ""
    private var value = ""
    private var isProtected = false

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
            "Entry" -> entries += OpenEntry(if (path.last() == "History") entries.last().historyCount++ else -1)
            "String" -> { key = ""; value = ""; isProtected = false }
            "Value" -> isProtected = PROTECTED.any { attributes.getValue(it).toBoolean() }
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
            parent == "String" && name == "Key" -> key = text.toString().trim()
            parent == "String" && name == "Value" -> value = text.toString()
            name == "String" -> if (!isProtected && value != value.trim() && key.isNotEmpty()) entries.last().fields[key] = value
            name == "Entry" -> {
                val entry = entries.removeLast()
                // A historic version belongs to the entry around it.
                val id = if (entry.historyIndex >= 0) entries.last().id else entry.id
                if (id != null && entry.fields.isNotEmpty()) untrimmed[VersionKey(id, entry.historyIndex)] = entry.fields
            }
        }
        text.setLength(0)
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
