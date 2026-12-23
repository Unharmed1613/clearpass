package eu.clearpass.app.vault

import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import java.text.Normalizer
import java.util.Locale

/**
 * Entries outside the recycle bin that contain every word of [query] in title, user name, address or notes.
 * Never looks at passwords or other fields. Entries that match by title alone come first, then by title.
 */
fun Vault.search(query: String): List<Entry> {
    val words = query.normalized().split(whitespace).filter { it.isNotEmpty() }
    if (words.isEmpty()) return emptyList()
    class Hit(val entry: Entry, val title: String, val inTitle: Boolean)
    val hits = mutableListOf<Hit>()
    fun visit(folder: Group) {
        if (folder.uuid == recycleBinId) return
        for (entry in folder.entries) {
            val draft = entry.toDraft()
            val title = draft.title.normalized()
            val texts = listOf(title, draft.userName.normalized(), draft.url.normalized(), draft.notes.normalized())
            if (words.all { word -> texts.any { word in it } }) hits += Hit(entry, title, words.all { it in title })
        }
        folder.groups.forEach(::visit)
    }
    visit(root)
    return hits.sortedWith(compareBy({ !it.inTitle }, { it.title })).map { it.entry }
}

private val whitespace = Regex("\\s+")
private val accents = Regex("\\p{Mn}+")

private fun String.normalized(): String = Normalizer.normalize(this, Normalizer.Form.NFD).replace(accents, "").lowercase(Locale.ROOT)
