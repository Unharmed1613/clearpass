package eu.clearpass.app.ui.vault

import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import eu.clearpass.app.autofill.isAddressField
import eu.clearpass.app.autofill.isLinkField
import eu.clearpass.app.vault.Vault
import java.text.Collator
import java.util.Locale
import java.util.UUID

data class FolderList(val folders: List<Group>, val entries: List<Entry>)

/** What is in a folder, in the order of the language. [id] null: the root. The recycle bin is left out, it has its own screen. */
fun Vault.listFolder(id: UUID?, locale: Locale): FolderList {
    val folder = (if (id == null) root else folder(id)) ?: return FolderList(emptyList(), emptyList())
    val byName = Collator.getInstance(locale)
    return FolderList(
        folder.groups.filter { it.uuid != recycleBinId }.sortedWith { a, b -> byName.compare(a.name, b.name) },
        folder.entries.sortedWith { a, b -> byName.compare(a.fields.title?.content.orEmpty(), b.fields.title?.content.orEmpty()) },
    )
}

private val shownFields = setOf(BasicField.Title, BasicField.UserName, BasicField.Password, BasicField.Url, BasicField.Notes).map { it.key }.toSet()

/** Fields that clearpass keeps but does not show yet, such as one-time codes. */
fun Entry.hiddenFields(): Int = fields.keys.count { it !in shownFields && !isLinkField(it) && !isAddressField(it) }

/** The address to open in the browser, null if it is anything but a website. Other schemes could start apps or open files. */
fun webAddress(text: String): String? {
    val address = text.trim()
    val full = when {
        "://" in address -> address
        SCHEME.containsMatchIn(address) -> return null
        else -> "https://$address"
    }
    return full.takeIf { WEB.matches(it) }
}

/** Such as `javascript:`, but not a host with a port. */
private val SCHEME = Regex("""^[^/:]+:(?!\d)""")
private val WEB = Regex("""https?://[^/?#\s]+(?:[/?#]\S*)?""", RegexOption.IGNORE_CASE)
