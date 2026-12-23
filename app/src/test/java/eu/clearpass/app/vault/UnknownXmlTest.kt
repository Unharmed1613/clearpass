package eu.clearpass.app.vault

import app.keemobile.kotpass.database.modifiers.modifyEntry
import app.keemobile.kotpass.database.modifiers.withHistory
import app.keemobile.kotpass.models.EntryValue
import eu.clearpass.app.TestVaults
import eu.clearpass.app.entryTitled
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.models.DatabaseContent
import app.keemobile.kotpass.models.XmlContext
import app.keemobile.kotpass.xml.DefaultXmlContentParser
import app.keemobile.kotpass.xml.XmlContentParser
import eu.clearpass.app.allEntries
import eu.clearpass.app.secret
import java.io.ByteArrayOutputStream
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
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

    /** A file whose XML was changed by [change], as another app could have written it. */
    private fun fileWith(vault: Vault, change: (String) -> String): ByteArray {
        val writer = object : XmlContentParser by DefaultXmlContentParser {
            override fun marshalContent(context: XmlContext.Encode, content: DatabaseContent, pretty: Boolean): String {
                val xml = DefaultXmlContentParser.marshalContent(context, content, pretty)
                return change(xml).also { assertFalse("nothing was changed", it == xml) }
            }
        }
        return ByteArrayOutputStream().also { vault.db.encode(it, writer) }.toByteArray()
    }

    private fun open(bytes: ByteArray) = VaultCodec.decode(bytes, TestVaults.credentials)

    /** An empty sequence means "use the default one". kotpass drops the whole association. */
    @Test fun keepsAutoTypeWithoutSequence() {
        val association = "<Association><Window>Fenster *</Window><KeystrokeSequence/></Association>"
        val vault = open(fileWith(TestVaults.open("keepassxc")) { it.replaceFirst("</AutoType>", "$association</AutoType>") })
        fun Vault.windows() = allEntries().flatMap { it.history + it }.flatMap { it.autoType?.items.orEmpty() }.filter { it.window == "Fenster *" }
        assertEquals(listOf(""), vault.windows().map { it.keystrokeSequence })
        assertEquals(listOf(""), TestVaults.reopen(vault).windows().map { it.keystrokeSequence })
        assertEquals(TestVaults.open("keepassxc").allEntries().sumOf { it.autoType?.items.orEmpty().size } + 1, vault.allEntries().sumOf { e -> (e.history + e).sumOf { it.autoType?.items.orEmpty().size } })
        assertEquals(emptySet<String>(), vault.unknownElements)
    }

    @Test fun reportsCustomDataWithoutValue() {
        val vault = open(fileWith(TestVaults.open("keepassxc")) { it.replaceFirst("</CustomData>", "<Item><Key>leer</Key><Value/></Item></CustomData>") })
        assertEquals(setOf("Item/Value"), vault.unknownElements)
    }

    @Test fun keepsSpacesInFolders() {
        val now = Instant.parse("2027-01-02T03:04:05Z")
        val (vault, id) = TestVaults.empty().let { it.addFolder(it.root.uuid, " Ordner ", now) }
        assertEquals(" Ordner ", TestVaults.reopen(vault).folder(id)!!.name)
    }

    /** kotpass would read all later passwords wrongly without an error. */
    @Test fun refusesProtectedAttachmentsOfTheOldFormat() {
        val bytes = fileWith(TestVaults.open("v3")) { it.replaceFirst(Regex("<Binary ID="), "<Binary Protected=\"True\" ID=") }
        assertSame(OpenError.UnsupportedContent, assertThrows(VaultException::class.java) { open(bytes) }.error)
    }

    /** kotpass counts attachments differently if the file holds one twice, and would mix them up. */
    @Test fun refusesAmbiguousAttachments() {
        val bytes = fileWith(TestVaults.open("keepassxc")) { it.replaceFirst(Regex("Ref=\"\\d+\""), "Ref=\"9\"") }
        assertSame(OpenError.UnsupportedContent, assertThrows(VaultException::class.java) { open(bytes) }.error)
    }

    @Test fun duplicateIdsAreSeparatedWhenOpening() {
        val now = Instant.parse("2027-01-02T03:04:05Z")
        val (one, id) = TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("a", "", "eins", "", ""), now) }
        val (two, other) = one.addEntry(one.root.uuid, EntryDraft("b", "", "zwei", "", ""), now)
        val twin = two.entry(other)!!.copy(uuid = id)
        val vault = open(VaultCodec.encode(one.with((one.db as KeePassDatabase.Ver4x).let { db ->
            db.copy(content = db.content.copy(group = db.content.group.copy(entries = db.content.group.entries + twin)))
        })))
        assertNotNull(vault.entry(id))
        val edited = vault.editEntry(id, EntryDraft("neu", "", "drei", "", ""), now)
        assertEquals(setOf("drei", "zwei"), edited.allEntries().map { it.secret }.toSet())
        assertTrue(edited.deleteEntryForever(id, now).allEntries().size == 1)
    }
}
