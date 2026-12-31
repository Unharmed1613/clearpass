package eu.clearpass.app.importing

import app.keemobile.kotpass.constants.BasicField
import eu.clearpass.app.autofill.AppLink
import eu.clearpass.app.autofill.addressField
import eu.clearpass.app.autofill.isAddressField
import eu.clearpass.app.autofill.isLinkField
import eu.clearpass.app.autofill.toFields
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.xmlSafe
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.Instant

enum class ExportSource { BITWARDEN, CHROME, FIREFOX }

/** What an export file turned out to be. */
sealed interface ExportFile {
    class Readable(val source: ExportSource, val items: List<ImportedEntry>) : ExportFile

    /** From Bitwarden, but only Bitwarden can read it. */
    data object Encrypted : ExportFile
    data object Unknown : ExportFile
}

/** An entry on its way into the vault. [folder]: names from the top. [more]: other fields, those in [secret] are protected. */
class ImportedEntry(
    val folder: List<String>, val draft: EntryDraft, val more: Map<String, String> = emptyMap(), val secret: Set<String> = emptySet(),
    /** The oldest first. */
    val oldPasswords: List<OldPassword> = emptyList(),
)

data class OldPassword(val until: Instant, val password: String) {
    override fun toString() = "OldPassword"
}

private const val BYTE_ORDER_MARK = "\uFEFF"

/** Never fails: whatever is not an export is [ExportFile.Unknown]. */
fun readExport(bytes: ByteArray): ExportFile {
    val text = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix(BYTE_ORDER_MARK)
    } catch (_: CharacterCodingException) {
        return ExportFile.Unknown
    }
    return if (text.trimStart().startsWith("{")) readBitwarden(text) else readBrowser(text)
}

/** Collects the fields of an entry. Names from the file never hide another field and never count as a link to an app or address. */
internal class FieldCollector {
    val values = LinkedHashMap<String, String>()
    val secret = HashSet<String>()

    fun own(name: String, text: String?, protect: Boolean = false) {
        if (text.isNullOrBlank()) return
        values[name] = text
        if (protect) secret += name
    }

    fun given(name: String, text: String?, protect: Boolean) {
        val base = name.xmlSafe().trim().ifEmpty { "Field" }
        val free = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base ($it)" }
            .first { it !in values && it !in BASIC && !isLinkField(it) && !isAddressField(it) }
        own(free, text, protect)
    }

    fun address(address: String) = own(generateSequence(0) { it + 1 }.map(::addressField).first { it !in values }, address)

    fun app(packageName: String) {
        if (packageName.isEmpty() || values.any { isLinkField(it.key) && it.value == packageName }) return
        val suffix = generateSequence(0) { it + 1 }.map { if (it == 0) "" else "_$it" }.first { suffix -> AppLink("x", emptySet()).toFields(suffix).keys.none { it in values } }
        values += AppLink(packageName, emptySet()).toFields(suffix)
    }

    private companion object {
        val BASIC = BasicField.entries.map { it.key }.toSet()
    }
}
