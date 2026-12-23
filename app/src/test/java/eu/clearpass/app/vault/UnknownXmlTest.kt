package eu.clearpass.app.vault

import app.keemobile.kotpass.database.modifiers.modifyEntry
import app.keemobile.kotpass.database.modifiers.withHistory
import app.keemobile.kotpass.models.EntryValue
import eu.clearpass.app.TestVaults
import eu.clearpass.app.entryTitled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class UnknownXmlTest {
    @Test fun findsUnknownElement() =
        assertEquals(setOf("Entry/UnbekanntesFeld"), TestVaults.open("unknown-xml").unknownElements)

    @Test fun knownVaultsAreClean() {
        for (file in listOf("keepassxc", "argon2d", "v3")) assertEquals(file, emptySet<String>(), TestVaults.open(file).unknownElements)
    }

    @Test fun createdVaultIsClean() = assertEquals(emptySet<String>(), TestVaults.reopen(TestVaults.empty()).unknownElements)

    @Test fun reportsNamesNeverValues() =
        assertFalse(TestVaults.open("unknown-xml").unknownElements.any { "bleibt?" in it })

    /** kotpass trims unprotected values, which would silently change a password that ends with a space. */
    @Test fun keepsSpacesAtTheEdges() {
        val vault = TestVaults.open("keepassxc")
        val id = vault.entryTitled("Testbank").uuid
        fun set(text: String) = EntryValue.Plain(text)
        val db = vault.db
            .modifyEntry(id) { copy(fields = fields + ("Password" to set("  old & \"odd\" ")) + ("Leer" to set("   "))) }
            .modifyEntry(id) { withHistory { copy(fields = fields + ("Password" to set("\tnew "))) } }
        val again = TestVaults.reopen(Vault(db)).entry(id)!!
        assertEquals("\tnew ", again.fields.password?.content)
        assertEquals("   ", again.fields["Leer"]?.content)
        assertEquals("  old & \"odd\" ", again.history.last().fields.password?.content)
    }
}
