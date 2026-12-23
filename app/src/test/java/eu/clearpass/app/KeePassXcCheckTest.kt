package eu.clearpass.app

import app.keemobile.kotpass.models.Entry
import eu.clearpass.app.merge.mergeVaults
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.KdfTuning
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.addFolder
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.editEntry
import eu.clearpass.app.vault.moveEntry
import eu.clearpass.app.vault.recycleEntry
import eu.clearpass.app.vault.toDraft
import java.io.File
import java.nio.ByteBuffer
import java.time.Instant
import java.util.Base64
import java.util.UUID
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element

/**
 * Lets KeePassXC read what clearpass wrote. Runs only if the environment variable KEEPASSXC_CLI names keepassxc-cli.
 */
class KeePassXcCheckTest {
    @get:Rule val folder = TemporaryFolder()
    private val cli = System.getenv("KEEPASSXC_CLI").orEmpty()
    private val t0 = Instant.parse("2027-01-02T09:00:00Z")

    @Before fun needsKeePassXc() = assumeTrue("KEEPASSXC_CLI is not set", File(cli).isFile)

    /** Title, user name, password, address and notes of a version. */
    private data class Version(val texts: List<String>)

    private fun Entry.asVersion() = toDraft().run { Version(listOf(title, userName, password, url, notes)) }

    private fun Vault.expected() = allEntries().associate { entry -> entry.uuid to (entry.history + entry).map { it.asVersion() } }

    private fun Element.children(name: String) = (0 until childNodes.length).map { childNodes.item(it) }.filterIsInstance<Element>().filter { it.tagName == name }

    private fun Element.version(): Version {
        val fields = children("String").associate { it.children("Key").single().textContent to it.children("Value").single().textContent }
        return Version(listOf("Title", "UserName", "Password", "URL", "Notes").map { fields[it].orEmpty() })
    }

    private fun readWithKeePassXc(vault: Vault): Map<UUID, List<Version>> {
        val file = folder.newFile().apply { writeBytes(VaultCodec.encode(vault)) }
        val output = folder.newFile()
        val process = ProcessBuilder(cli, "export", "-q", "-f", "xml", file.path)
            .redirectOutput(output).redirectError(folder.newFile()).start()
        process.outputStream.use { it.write("${TestVaults.PASSWORD}\n".toByteArray()) }
        assertTrue(process.waitFor(30, TimeUnit.SECONDS))
        assertEquals("KeePassXC could not read the file", 0, process.exitValue())
        val entries = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(output).getElementsByTagName("Entry")
        return (0 until entries.length).map { entries.item(it) as Element }.filter { (it.parentNode as Element).tagName == "Group" }.associate { entry ->
            val id = ByteBuffer.wrap(Base64.getDecoder().decode(entry.children("UUID").single().textContent.trim())).let { UUID(it.long, it.long) }
            id to entry.children("History").flatMap { it.children("Entry") }.map { it.version() } + entry.version()
        }
    }

    private fun Vault.set(id: UUID, password: String, seconds: Long) =
        editEntry(id, entry(id)!!.toDraft().copy(password = password), t0.plusSeconds(seconds))

    @Test fun readsCreatedEditedAndMergedVault() {
        var base = VaultCodec.create("Gegenprobe", TestVaults.credentials, KdfTuning.newParameters(3))
        val work = base.addFolder(base.root.uuid, "Arbeit <&> 漢字", t0).also { base = it.first }.second
        val ids = (1..5).map { i ->
            base.addEntry(if (i % 2 == 0) work else base.root.uuid, EntryDraft("Eintrag $i ÄÖÜß 🔑", "erika$i", " p<&>\"' $i ", "https://$i.example/?a=1&b=2", "Zeile 1\nZeile 2"), t0)
                .also { base = it.first }.second
        }
        assertEquals(base.expected(), readWithKeePassXc(base))

        val phone = base.set(ids[0], "Handy", 10).set(ids[1], "nur Handy", 11).moveEntry(ids[2], work, t0.plusSeconds(12)).recycleEntry(ids[3], t0.plusSeconds(13))
        val computer = base.set(ids[0], "PC", 20).recycleEntry(ids[1], t0.plusSeconds(21)).deleteEntryForever(ids[4], t0.plusSeconds(22))
        val merged = mergeVaults(phone, computer, base).vault
        assertEquals(4, merged.allEntries().size)
        assertEquals(listOf(" p<&>\"' 1 ", "Handy", "PC"), merged.expected().getValue(ids[0]).map { it.texts[2] })
        assertEquals(merged.expected(), readWithKeePassXc(merged))
    }

    @Test fun readsItsOwnVaultAfterEditing() {
        for (name in listOf("keepassxc", "argon2d", "v3")) {
            val vault = TestVaults.open(name)
            val edited = vault.set(vault.entryTitled("Testbank").uuid, "neu", 1)
            assertEquals(name, edited.expected(), readWithKeePassXc(edited))
        }
    }
}
