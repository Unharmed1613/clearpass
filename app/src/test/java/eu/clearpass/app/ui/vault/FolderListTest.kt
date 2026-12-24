package eu.clearpass.app.ui.vault

import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.entryTitled
import eu.clearpass.app.title
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.addFolder
import eu.clearpass.app.vault.recycleEntry
import java.time.Instant
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderListTest {
    private val now = Instant.parse("2027-01-02T09:00:00Z")

    @Test fun sortsByLanguageRulesAndHidesBin() {
        var vault = TestVaults.empty()
        val root = vault.root.uuid
        for (title in listOf("Birne", "Äpfel", "apfel", "Weg")) vault = vault.addEntry(root, EntryDraft(title, "", "", "", ""), now).first
        vault = vault.addFolder(root, "Zoo", now).first
        vault = vault.addFolder(root, "ähnlich", now).first
        vault = vault.recycleEntry(vault.entryTitled("Weg").uuid, now)
        val list = vault.listFolder(null, Locale.GERMAN)
        assertEquals(listOf("apfel", "Äpfel", "Birne"), list.entries.map { it.title })
        assertEquals(listOf("ähnlich", "Zoo"), list.folders.map { it.name })
        assertEquals(listOf("Weg"), vault.listFolder(vault.recycleBinId, Locale.GERMAN).entries.map { it.title })
    }

    @Test fun missingFolderIsEmpty() =
        assertEquals(FolderList(emptyList(), emptyList()), TestVaults.empty().listFolder(java.util.UUID.randomUUID(), Locale.GERMAN))

    @Test fun countsFieldsThatAreNotShown() {
        val vault = TestVaults.open("keepassxc")
        val withOtp = vault.allEntries().first { "otp" in it.fields.keys }
        assertTrue(withOtp.hiddenFields() >= 1)
        val plain = TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("A", "b", "c", "d", "e"), now) }
        assertEquals(0, plain.first.entry(plain.second)!!.hiddenFields())
    }

    @Test fun onlyWebAddressesOpen() {
        assertEquals("https://example.org", webAddress("example.org"))
        assertEquals("https://example.org:8443/x", webAddress("example.org:8443/x"))
        assertEquals("https://example.org/x", webAddress(" https://example.org/x "))
        assertEquals("HTTP://example.org", webAddress("HTTP://example.org"))
        for (bad in listOf("", "  ", "javascript:alert(1)", "intent://x#Intent;end", "file:///etc", "content://x", "androidapp://com.x", "https://", "zwei wörter", "https:///x")) {
            assertNull(bad, webAddress(bad))
        }
    }
}
