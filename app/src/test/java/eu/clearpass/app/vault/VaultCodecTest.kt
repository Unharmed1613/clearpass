package eu.clearpass.app.vault

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.models.FormatVersion
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.dump
import eu.clearpass.app.entryTitled
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultCodecTest {
    private val files = listOf("keepassxc", "argon2d", "v3")

    private fun errorOf(bytes: ByteArray, password: String = TestVaults.PASSWORD): OpenError =
        assertThrows(VaultException::class.java) { VaultCodec.decode(bytes, VaultCodec.credentials(password)) }
            .also { assertNull("must not carry vault data", it.cause) }.error

    @Test fun opensVaultsFromAllVersions() {
        for (file in files) assertTrue(file, TestVaults.open(file).allEntries().any { it.fields.title?.content == "Testbank" })
    }

    @Test fun wrongPassword() {
        for (file in listOf("keepassxc", "v3")) assertSame(file, OpenError.WrongPasswordOrDamaged, errorOf(TestVaults.bytes(file), "falsch"))
    }

    @Test fun truncatedOrChangedFile() {
        for (file in listOf("keepassxc", "v3")) {
            val good = TestVaults.bytes(file)
            assertSame(file, OpenError.WrongPasswordOrDamaged, errorOf(good.copyOf(good.size * 2 / 3)))
            val changed = good.copyOf().also { it[it.size / 2]++ }
            assertSame(file, OpenError.WrongPasswordOrDamaged, errorOf(changed))
        }
    }

    @Test fun emptyOrForeignFile() {
        assertSame(OpenError.NotAVault, errorOf(ByteArray(0)))
        assertSame(OpenError.NotAVault, errorOf("hello".toByteArray()))
        assertSame(OpenError.NotAVault, errorOf("a long text that is no vault at all".repeat(50).toByteArray()))
    }

    /** Whoever can write to the file could otherwise lock out its owner, because the work comes before every check. */
    @Test(timeout = 60_000) fun absurdWorkIsRefused() {
        val newer = listOf("argon2d" to 'I', "keepassxc" to 'R').map { (file, name) ->
            TestVaults.bytes(file).also { bytes ->
                // Type 5 (64 bits), a name of one letter, eight bytes of value.
                val at = bytes.indices.first { i -> listOf(5, 1, 0, 0, 0, name.code, 8, 0, 0, 0).withIndex().all { (j, b) -> bytes[i + j].toInt() == b } }
                bytes[at + 14] = 0x7F
            }
        }
        val older = TestVaults.bytes("v3").also { bytes ->
            // Fields of one byte type and two bytes length; type 6 is the number of rounds.
            var at = 12
            while (bytes[at].toInt() != 6) at += 3 + (bytes[at + 1].toInt() and 0xFF)
            bytes[at + 7] = 0x7F
        }
        for (bytes in newer + older) assertSame(OpenError.WrongPasswordOrDamaged, errorOf(bytes))
    }

    @Test fun newerFormatIsNamedAsSuch() {
        val future = TestVaults.bytes("keepassxc").also { it[10] = 5 }
        assertSame(OpenError.UnsupportedVersion, errorOf(future))
    }

    @Test fun createdVaultOpensAgain() {
        val password = "Schlüssel-ÄÖÜß-🔑"
        val vault = VaultCodec.create("Täglich 🔐", VaultCodec.credentials(password), TestVaults.fastKdf)
        val again = VaultCodec.decode(VaultCodec.encode(vault), VaultCodec.credentials(password))
        assertEquals("Täglich 🔐", again.db.content.meta.name)
        assertEquals(4, again.db.header.version.major.toInt())
        assertTrue(again.db.content.meta.recycleBinEnabled)
        assertNull(again.recycleBinId)
        assertEquals(vault.dump(), again.dump())
    }

    @Test fun roundTripKeepsEverything() {
        for (file in files) {
            val vault = TestVaults.open(file)
            assertEquals(file, vault.dump(), TestVaults.reopen(vault).dump())
        }
    }

    /** Files of version 4.0 have no place for the previous folder and other newer data. */
    @Test fun olderFileKeepsNewerData() {
        val db = TestVaults.open("keepassxc").db as KeePassDatabase.Ver4x
        val vault = Vault(db.copy(header = db.header.copy(version = FormatVersion(4, 0))))
        assertEquals(vault.dump(), TestVaults.reopen(vault).dump())
    }

    @Test fun findsEntriesAndFolders() {
        val vault = TestVaults.open("keepassxc")
        val entry = vault.entryTitled("Testbank")
        val folder = checkNotNull(vault.folderOf(entry.uuid))
        assertSame(entry, vault.entry(entry.uuid))
        assertTrue(folder.entries.any { it === entry })
        assertSame(folder, vault.folder(folder.uuid))
        assertTrue(vault.isInRecycleBin(checkNotNull(vault.recycleBinId)))
        assertTrue(!vault.isInRecycleBin(vault.root.uuid))
    }
}
