package eu.clearpass.app.vault

import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import java.util.UUID

// KeePass lets a field point elsewhere: {REF:P@I:<id>} is the password of another entry, {S:Name} a field of its own.
// https://keepass.info/help/base/fieldrefs.html

private val PLACEHOLDER = Regex("""\{REF:([TUPAN])@([TUPANIO]):([^{}]+)\}|\{S:([^{}]+)\}""", RegexOption.IGNORE_CASE)

/** Enough for any real vault. References in a circle would otherwise never end, or grow without limit. */
private const val MOST_REPLACEMENTS = 100

private val NAMES = mapOf('T' to "Title", 'U' to "UserName", 'P' to "Password", 'A' to "URL", 'N' to "Notes")

fun hasPlaceholder(text: String) = PLACEHOLDER.containsMatchIn(text)

/**
 * The entry as it is meant, with every placeholder filled in. For showing, copying and filling in only:
 * an edit starts from [toDraft], so that the placeholders stay in the file.
 */
fun Vault.filledDraft(entry: Entry): EntryDraft {
    fun filled(name: String): String {
        var left = MOST_REPLACEMENTS
        fun fill(text: String, from: Entry): String = PLACEHOLDER.replace(text) { match ->
            if (left == 0) return@replace match.value
            left--
            val (wanted, searchIn, sought, own) = match.destructured
            val source = if (own.isEmpty()) referenced(searchIn.uppercase()[0], sought) else from
            val key = if (own.isEmpty()) NAMES.getValue(wanted.uppercase()[0]) else own
            // What leads nowhere stays as written, as in KeePass.
            source?.let { it.text(key) }?.let { fill(it, source) } ?: match.value
        }
        return fill(entry.text(name).orEmpty(), entry)
    }
    return EntryDraft(filled("Title"), filled("UserName"), filled("Password"), filled("URL"), filled("Notes"))
}

private fun Entry.text(name: String): String? =
    fields[name]?.content ?: fields.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value?.content

/** The first entry that fits. Only its id also reaches into the recycle bin. */
private fun Vault.referenced(searchIn: Char, sought: String): Entry? {
    if (searchIn == 'I') return sought.toId()?.let(::entry)
    fun Entry.fits() = if (searchIn == 'O') {
        fields.entries.any { (name, value) -> name !in NAMES.values && value.content.contains(sought, ignoreCase = true) }
    } else {
        text(NAMES.getValue(searchIn))?.contains(sought, ignoreCase = true) == true
    }
    fun find(folder: Group): Entry? = if (folder.uuid == recycleBinId) null
    else folder.entries.firstOrNull { it.fits() } ?: folder.groups.firstNotNullOfOrNull(::find)
    return find(root)
}

/** KeePass writes the id as 32 hex digits without dashes. */
private fun String.toId(): UUID? =
    takeIf { it.length == 32 && it.all { c -> c.digitToIntOrNull(16) != null } }
        ?.let { UUID(java.lang.Long.parseUnsignedLong(it.take(16), 16), java.lang.Long.parseUnsignedLong(it.drop(16), 16)) }
