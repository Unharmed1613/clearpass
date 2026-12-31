package eu.clearpass.app.importing

import app.keemobile.kotpass.models.EntryValue
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.allFolders
import eu.clearpass.app.autofill.Check
import eu.clearpass.app.autofill.FillTarget
import eu.clearpass.app.autofill.check
import eu.clearpass.app.entryTitled
import eu.clearpass.app.secret
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.addFolder
import eu.clearpass.app.vault.recycleEntry
import eu.clearpass.app.vault.toDraft
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class AddImportedTest {
    private val now = Instant.parse("2026-12-31T10:00:00Z")
    private val bank = EntryDraft("Bank", "me", "geheim", "https://bank.example/login", "")
    private fun item(draft: EntryDraft = bank, folder: List<String> = emptyList(), more: Map<String, String> = emptyMap(), secret: Set<String> = emptySet(), old: List<OldPassword> = emptyList()) =
        ImportedEntry(folder, draft, more, secret, old)

    @Test fun everythingArrivesInTheFile() {
        val old = OldPassword(Instant.parse("2026-01-02T03:04:05.678Z"), "alt")
        val vault = TestVaults.reopen(TestVaults.empty().addImported(listOf(item(more = mapOf("PIN" to "1234", "Filiale" to "Mitte"), secret = setOf("PIN"), old = listOf(old))), now))
        val entry = vault.allEntries().single()
        assertEquals(bank, entry.toDraft())
        assertTrue(entry.fields["PIN"] is EntryValue.Encrypted)
        assertEquals("1234", entry.fields["PIN"]?.content)
        assertTrue(entry.fields["Filiale"] is EntryValue.Plain)
        assertEquals("alt", entry.history.single().secret)
        assertEquals(Instant.parse("2026-01-02T03:04:05Z"), entry.history.single().times?.lastModificationTime)
        assertEquals(now, entry.times?.lastModificationTime)
    }

    @Test fun foldersAreCreatedOnceAndExistingOnesUsed() {
        val (vault, id) = TestVaults.empty().let { it.addFolder(it.root.uuid, "Geld", now) }
        val result = vault.addImported(listOf(item(folder = listOf("Geld", "Banken")), item(bank.copy(userName = "du"), listOf("Geld", "Banken")), item(bank.copy(userName = "er"), listOf("Geld"))), now)
        assertEquals(listOf("Geld", "Banken"), result.allFolders().drop(1).map { it.name })
        assertEquals("er", result.folder(id)!!.entries.single().toDraft().userName)
        assertEquals(2, result.folder(id)!!.groups.single().entries.size)
    }

    @Test fun whatIsAlreadyThereIsLeftOut() {
        val (vault, _) = TestVaults.empty().let { it.addEntry(it.root.uuid, bank, now) }
        val other = item(bank.copy(password = "anders"))
        val plan = vault.planImport(listOf(item(bank.copy(title = "x", url = "https://www.bank.example/")), other, other, item(bank.copy(userName = "du"))))
        assertEquals(2, plan.known)
        assertEquals(listOf("me", "du"), plan.new.map { it.draft.userName })
    }

    @Test fun aDuplicateThatKnowsMoreIsTaken() {
        val (vault, _) = TestVaults.empty().let { it.addEntry(it.root.uuid, bank, now) }
        assertEquals(1, vault.planImport(listOf(item(more = mapOf("otp" to "x")))).new.size)
        assertEquals(1, vault.planImport(listOf(item(bank.copy(notes = "wichtig")))).new.size)
        val again = vault.addImported(listOf(item(more = mapOf("otp" to "x"))), now)
        assertEquals(0, again.planImport(listOf(item(more = mapOf("otp" to "x")))).new.size)
    }

    @Test fun withoutAnAddressTheTitleCounts() {
        val note = EntryDraft("Notiz", "", "", "", "Text")
        val vault = TestVaults.empty().addImported(listOf(item(note)), now)
        assertEquals(1, vault.planImport(listOf(item(note))).known)
        assertEquals(1, vault.planImport(listOf(item(note.copy(title = "Andere")))).new.size)
    }

    @Test fun whatIsInTheRecycleBinDoesNotCount() {
        val vault = TestVaults.empty().let { it.addEntry(it.root.uuid, bank, now) }.let { (vault, id) -> vault.recycleEntry(id, now) }
        assertEquals(1, vault.planImport(listOf(item())).new.size)
        // Nor is it used as a folder.
        val name = vault.folder(vault.recycleBinId!!)!!.name
        assertEquals(2, vault.addImported(listOf(item(folder = listOf(name))), now).root.groups.size)
    }

    @Test fun nothingToAddReturnsTheSameVault() = TestVaults.empty().let { assertSame(it, it.addImported(emptyList(), now)) }

    @Test fun moreAddressesAreFilledInToo() {
        val entry = TestVaults.empty().addImported(listOf(item(more = mapOf("KP2A_URL" to "https://konto.example", "KP2A_URL_1" to "https://drei.example"))), now).entryTitled("Bank")
        for (host in listOf("bank.example", "konto.example", "login.drei.example")) assertEquals(host, Check.FITS, entry.check(FillTarget.Web(host, true)))
        assertEquals(Check.OTHER_SITE, entry.check(FillTarget.Web("evil.com", true)))
    }

    @Test fun manyEntriesAreQuick() {
        val many = List(5000) { item(bank.copy(userName = "u$it"), listOf("F${it % 50}")) }
        val start = System.nanoTime()
        val vault = TestVaults.empty().addImported(TestVaults.empty().planImport(many).new, now)
        assertEquals(5000, vault.planImport(many).known)
        val millis = (System.nanoTime() - start) / 1_000_000
        assertTrue("$millis ms", millis < 5000)
    }
}
