package eu.clearpass.app.importing

import app.keemobile.kotpass.models.Group
import eu.clearpass.app.autofill.hostOf
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.addEntries
import eu.clearpass.app.vault.newEntry
import eu.clearpass.app.vault.toDraft
import eu.clearpass.app.vault.withOldPassword
import eu.clearpass.app.vault.xmlSafe
import java.time.Instant

/** [known]: how many are left out because the vault or the file already has them. */
class ImportPlan(val new: List<ImportedEntry>, val known: Int)

private class Login(val place: String, val userName: String, val password: String) {
    override fun equals(other: Any?) = other is Login && place == other.place && userName == other.userName && password == other.password
    override fun hashCode() = 31 * (31 * place.hashCode() + userName.hashCode()) + password.hashCode()
}

private class Known(val notes: String, val field: (String) -> String?)

/** The path does not matter, because browsers store it differently. Without a host the title has to be the same too. */
private fun EntryDraft.login() = Login(hostOf(url)?.let { "host $it" } ?: "title ${title.xmlSafe()} ${url.xmlSafe()}", userName.xmlSafe(), password.xmlSafe())

/** Leaves out what is there already, unless the new one knows something more. */
fun Vault.planImport(items: List<ImportedEntry>): ImportPlan {
    val known = HashMap<Login, MutableList<Known>>()
    fun remember(draft: EntryDraft, field: (String) -> String?) { known.getOrPut(draft.login()) { mutableListOf() } += Known(draft.notes.xmlSafe(), field) }
    fun visit(folder: Group) {
        if (folder.uuid == recycleBinId) return
        folder.entries.forEach { entry -> remember(entry.toDraft()) { entry.fields[it]?.content } }
        folder.groups.forEach(::visit)
    }
    visit(root)
    val new = items.filter { item ->
        val notes = item.draft.notes.xmlSafe()
        val same = known[item.draft.login()].orEmpty().any { old -> (notes.isBlank() || notes == old.notes) && item.more.all { (name, text) -> old.field(name) == text.xmlSafe() } }
        if (!same) remember(item.draft) { item.more[it]?.xmlSafe() }
        !same
    }
    return ImportPlan(new, items.size - new.size)
}

fun Vault.addImported(items: List<ImportedEntry>, now: Instant): Vault = addEntries(
    items.map { item -> item.folder to item.oldPasswords.fold(newEntry(item.draft, item.more, item.secret, now)) { entry, old -> entry.withOldPassword(old.password, old.until) } }, now,
)
