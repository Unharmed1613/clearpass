package eu.clearpass.app.vault

import app.keemobile.kotpass.models.EntryValue
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.allFolders
import eu.clearpass.app.describe
import eu.clearpass.app.entryTitled
import eu.clearpass.app.secret
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultEditTest {
    private val now = Instant.parse("2027-01-02T03:04:05.678Z")
    private val nowInFile = Instant.parse("2027-01-02T03:04:05Z")
    private val draft = EntryDraft("Laden", "erika", "geheim 1", "https://laden.example", "Notiz")

    private fun Vault.tombstones() = db.content.deletedObjects.filter { it.deletionTime == nowInFile }.map { it.id }.toSet()

    private fun withEntry(): Pair<Vault, UUID> = TestVaults.empty().let { it.addEntry(it.root.uuid, draft, now) }

    @Test fun addedEntryIsComplete() {
        val (vault, id) = withEntry()
        val entry = TestVaults.reopen(vault).entry(id)!!
        assertEquals(draft, entry.toDraft())
        assertEquals(nowInFile, entry.times?.creationTime)
        assertEquals(emptyList<Any>(), entry.history)
    }

    @Test fun editKeepsOldPasswordInHistory() {
        val (vault, id) = withEntry()
        val entry = TestVaults.reopen(vault.editEntry(id, draft.copy(password = "geheim 2"), now.plusSeconds(9))).entry(id)!!
        assertEquals("geheim 2", entry.secret)
        assertEquals("geheim 1", entry.history.last().secret)
        assertEquals(nowInFile.plusSeconds(9), entry.times?.lastModificationTime)
        assertEquals(nowInFile, entry.history.last().times?.lastModificationTime)
    }

    /** One-time codes, passkeys, attachments and everything else clearpass does not show yet. */
    @Test fun editKeepsUnknownFields() {
        val vault = TestVaults.open("keepassxc")
        val names = setOf("Title", "UserName", "Password", "URL", "Notes")
        for (old in vault.allEntries()) {
            val new = TestVaults.reopen(vault.editEntry(old.uuid, draft, now)).entry(old.uuid)!!
            fun rest(e: app.keemobile.kotpass.models.Entry) =
                e.copy(fields = e.fields.filterNot { it.key in names }, times = null, history = emptyList()).describe()
            assertEquals(rest(old), rest(new))
            assertEquals(draft, new.toDraft())
        }
    }

    @Test fun unchangedEditAddsNoHistory() {
        val (vault, id) = withEntry()
        assertSame(vault, vault.editEntry(id, draft, now.plusSeconds(9)))
    }

    @Test fun passwordStaysProtected() {
        val (vault, id) = withEntry()
        assertTrue(TestVaults.reopen(vault).entry(id)!!.fields.password is EntryValue.Encrypted)
        assertTrue(TestVaults.reopen(vault.editEntry(id, draft.copy(password = "x"), now)).entry(id)!!.fields.password is EntryValue.Encrypted)
    }

    /** One stray control character would make the whole file unreadable. */
    @Test fun charactersThatXmlCannotHoldDoNoHarm() {
        val (vault, id) = TestVaults.empty().let { it.addEntry(it.root.uuid, draft.copy(title = "A\u0000B\u000B", password = "p\u0001w"), now) }
        val (withFolder, folder) = vault.addFolder(vault.root.uuid, "F\u0002", now)
        val again = TestVaults.reopen(withFolder)
        assertEquals("AB", again.entry(id)!!.toDraft().title)
        assertEquals("p\u0001w", again.entry(id)!!.secret)
        assertEquals("F", again.folder(folder)!!.name)
    }

    @Test fun restoreVersionIsUndoable() {
        val (vault, id) = withEntry()
        val edited = vault.editEntry(id, draft.copy(password = "geheim 2"), now.plusSeconds(1))
        val restored = TestVaults.reopen(edited.restoreVersion(id, 0, now.plusSeconds(2))).entry(id)!!
        assertEquals("geheim 1", restored.secret)
        assertEquals("geheim 2", restored.history.last().secret)
        assertEquals(nowInFile.plusSeconds(2), restored.times?.lastModificationTime)
    }

    @Test fun moveKeepsTheEntry() {
        val (vault, id) = withEntry()
        val (two, folder) = vault.addFolder(vault.root.uuid, "Ordner", now)
        val moved = TestVaults.reopen(two.moveEntry(id, folder, now.plusSeconds(5)))
        assertEquals(folder, moved.folderOf(id)?.uuid)
        assertEquals(nowInFile.plusSeconds(5), moved.entry(id)!!.times?.locationChanged)
        assertEquals(nowInFile, moved.entry(id)!!.times?.lastModificationTime)
        assertEquals(1, moved.allEntries().size)
    }

    @Test fun recycleCreatesBinAndMoves() {
        val (vault, id) = withEntry()
        val recycled = TestVaults.reopen(vault.recycleEntry(id, now.plusSeconds(3)))
        assertNotNull(recycled.recycleBinId)
        assertTrue(recycled.isInRecycleBin(id))
        assertEquals(nowInFile.plusSeconds(3), recycled.entry(id)!!.times?.locationChanged)
        assertEquals(emptyList<Any>(), recycled.db.content.deletedObjects)
        assertEquals(recycled.recycleBinId, recycled.recycleEntry(id, now).recycleBinId)
    }

    @Test fun restoreGoesBackToOldFolder() {
        val (vault, id) = withEntry()
        val (two, folder) = vault.addFolder(vault.root.uuid, "Ordner", now)
        val recycled = TestVaults.reopen(two.moveEntry(id, folder, now).recycleEntry(id, now))
        assertEquals(folder, TestVaults.reopen(recycled.restoreEntry(id, now)).folderOf(id)?.uuid)
        val folderGone = recycled.recycleFolder(folder, now)
        assertEquals(folderGone.root.uuid, folderGone.restoreEntry(id, now).folderOf(id)?.uuid)
    }

    @Test fun deleteForeverLeavesTombstone() {
        val (vault, id) = withEntry()
        val before = TestVaults.open("keepassxc")
        val old = before.db.content.deletedObjects
        assertTrue("the test file has a tombstone already", old.isNotEmpty())
        val other = before.allEntries().first().uuid
        val gone = TestVaults.reopen(before.deleteEntryForever(other, now))
        assertNull(gone.entry(other))
        assertEquals(old.map { it.id }.toSet() + other, gone.db.content.deletedObjects.map { it.id }.toSet())
        assertEquals(setOf(id), vault.deleteEntryForever(id, now).tombstones())
    }

    @Test fun emptyBinLeavesTombstonesForAll() {
        val (vault, id) = withEntry()
        val (two, outer) = vault.addFolder(vault.root.uuid, "außen", now)
        val (three, inner) = two.addFolder(outer, "innen", now)
        val (four, second) = three.addEntry(inner, draft.copy(title = "zwei"), now)
        val full = four.recycleFolder(outer, now).recycleEntry(id, now)
        val empty = TestVaults.reopen(full.emptyRecycleBin(now))
        assertEquals(setOf(id, outer, inner, second), empty.tombstones())
        assertEquals(full.recycleBinId, empty.recycleBinId)
        assertEquals(emptyList<Any>(), empty.allEntries())
        assertEquals(2, empty.allFolders().size)
    }

    @Test fun foldersCanBeRenamedAndMoved() {
        val vault = TestVaults.empty()
        val (one, a) = vault.addFolder(vault.root.uuid, "a", now)
        val (two, b) = one.addFolder(vault.root.uuid, "b", now)
        val moved = TestVaults.reopen(two.moveFolder(b, a, now.plusSeconds(4)).renameFolder(a, "neu", now.plusSeconds(5)))
        assertEquals("neu", moved.folder(a)!!.name)
        assertEquals(nowInFile.plusSeconds(5), moved.folder(a)!!.times?.lastModificationTime)
        assertEquals(listOf(b), moved.folder(a)!!.groups.map { it.uuid })
        assertEquals(nowInFile.plusSeconds(4), moved.folder(b)!!.times?.locationChanged)
    }

    @Test fun folderCannotMoveIntoItself() {
        val vault = TestVaults.empty()
        val (one, a) = vault.addFolder(vault.root.uuid, "a", now)
        val (two, b) = one.addFolder(a, "b", now)
        for (target in listOf(a, b)) assertThrows(IllegalArgumentException::class.java) { two.moveFolder(a, target, now) }
    }

    @Test fun rootAndBinCannotBeRecycled() {
        val (vault, id) = withEntry()
        val (two, folder) = vault.recycleEntry(id, now).let { it.addFolder(it.root.uuid, "Ordner", now) }
        val bin = two.recycleBinId!!
        assertThrows(IllegalArgumentException::class.java) { two.recycleFolder(two.root.uuid, now) }
        assertThrows(IllegalArgumentException::class.java) { two.recycleFolder(bin, now) }
        val nested = two.moveFolder(bin, folder, now)
        assertThrows(IllegalArgumentException::class.java) { nested.recycleFolder(folder, now) }
    }

    @Test fun historyRespectsVaultLimit() {
        val (vault, id) = withEntry()
        var edited = vault
        for (i in 2..13) edited = edited.editEntry(id, draft.copy(password = "geheim $i"), now.plusSeconds(i.toLong()))
        assertEquals((3..12).map { "geheim $it" }, TestVaults.reopen(edited).entry(id)!!.history.map { it.secret })
    }

    /** The vault says how many versions to keep, not that old ones expire. */
    @Test fun oldVersionsDoNotExpire() {
        val (vault, id) = withEntry()
        val later = now.plusSeconds(3L * 365 * 24 * 3600)
        val edited = vault.editEntry(id, draft.copy(password = "neu"), later).editEntry(id, draft.copy(password = "neuer"), later)
        assertEquals(listOf("geheim 1", "neu"), edited.entry(id)!!.history.map { it.secret })
    }

    @Test fun editDoesNotTouchOtherEntries() {
        val vault = TestVaults.open("keepassxc")
        val id = vault.entryTitled("Testbank").uuid
        val edited = vault.editEntry(id, draft, now)
        for (entry in vault.allEntries().filter { it.uuid != id }) assertSame(entry, edited.entry(entry.uuid))
        assertNotEquals(vault.entry(id), edited.entry(id))
        assertFalse(edited.isInRecycleBin(id))
        assertSame(vault, edited.state)
    }

    @Test fun unknownIdIsRejected() {
        val vault = TestVaults.empty()
        assertThrows(IllegalArgumentException::class.java) { vault.editEntry(UUID.randomUUID(), draft, now) }
        assertThrows(IllegalArgumentException::class.java) { vault.addEntry(UUID.randomUUID(), draft, now) }
    }
}
