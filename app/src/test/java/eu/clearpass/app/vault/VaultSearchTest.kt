package eu.clearpass.app.vault

import app.keemobile.kotpass.database.modifiers.modifyEntry
import app.keemobile.kotpass.models.EntryValue
import eu.clearpass.app.TestVaults
import eu.clearpass.app.title
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class VaultSearchTest {
    private val now = Instant.parse("2027-01-02T03:04:05Z")

    private fun vaultOf(vararg drafts: EntryDraft): Vault =
        drafts.fold(TestVaults.empty()) { vault, draft -> vault.addEntry(vault.root.uuid, draft, now).first }

    private fun entry(title: String, user: String = "", password: String = "", url: String = "", notes: String = "") =
        EntryDraft(title, user, password, url, notes)

    private fun Vault.titles(query: String) = search(query).map { it.title }

    @Test fun findsInTitleUserUrlNotes() {
        val vault = vaultOf(entry("Wort"), entry("b", user = "Wort"), entry("c", url = "https://wort.example"), entry("d", notes = "ein Wort"), entry("e"))
        assertEquals(listOf("Wort", "b", "c", "d"), vault.titles("wort"))
    }

    @Test fun neverFindsByPasswordOrCustomField() {
        val vault = vaultOf(entry("a", password = "Suchwort"))
        val id = vault.search("a").single().uuid
        val db = vault.db.modifyEntry(id) { copy(fields = fields + ("PIN" to EntryValue.Plain("Suchwort"))) }
        assertEquals(emptyList<String>(), vault.with(db).titles("suchwort"))
    }

    @Test fun allWordsMustMatchInAnyField() {
        val vault = vaultOf(entry("Testbank", user = "timo"), entry("Testbank 2", user = "erika"))
        assertEquals(listOf("Testbank"), vault.titles("bank  timo"))
    }

    @Test fun ignoresCaseAndAccents() {
        val vault = vaultOf(entry("Müller"), entry("Café"))
        assertEquals(listOf("Müller"), vault.titles("muller"))
        assertEquals(listOf("Müller"), vault.titles("MÜLLER"))
        assertEquals(listOf("Café"), vault.titles("cafe"))
    }

    @Test fun skipsRecycleBin() {
        val vault = vaultOf(entry("Alt"), entry("Alt und da"))
        assertEquals(listOf("Alt und da"), vault.recycleEntry(vault.search("alt").first().uuid, now).titles("alt"))
    }

    @Test fun titleMatchesComeFirst() {
        val vault = vaultOf(entry("a", notes = "bank"), entry("Zebrabank"), entry("Ähre", notes = "bank"), entry("bank"), entry("z", url = "bank"))
        assertEquals(listOf("bank", "Zebrabank", "a", "Ähre", "z"), vault.titles("bank"))
    }

    @Test fun blankQueryReturnsNothing() {
        val vault = vaultOf(entry("a"))
        assertEquals(emptyList<String>(), vault.titles("") + vault.titles("   "))
    }
}
