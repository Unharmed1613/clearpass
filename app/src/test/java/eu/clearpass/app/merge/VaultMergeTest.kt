package eu.clearpass.app.merge

import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.modifiers.binaries
import app.keemobile.kotpass.database.modifiers.modifyBinaries
import app.keemobile.kotpass.database.modifiers.modifyContent
import app.keemobile.kotpass.models.BinaryData
import app.keemobile.kotpass.models.BinaryReference
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.Meta
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.allFolders
import eu.clearpass.app.dump
import eu.clearpass.app.secret
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.addFolder
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.editEntry
import eu.clearpass.app.vault.emptyRecycleBin
import eu.clearpass.app.vault.moveEntry
import eu.clearpass.app.vault.moveFolder
import eu.clearpass.app.vault.recycleEntry
import eu.clearpass.app.vault.recycleFolder
import eu.clearpass.app.vault.renameFolder
import eu.clearpass.app.vault.restoreEntry
import eu.clearpass.app.vault.restoreVersion
import eu.clearpass.app.vault.toDraft
import eu.clearpass.app.vault.withFasterUnlock
import java.time.Instant
import java.util.UUID
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultMergeTest {
    private val t0 = Instant.parse("2027-01-02T09:00:00Z")
    private val t10 = Instant.parse("2027-01-02T10:00:00Z")
    private val t11 = Instant.parse("2027-01-02T11:00:00Z")

    private fun draft(password: String, title: String = "Titel") = EntryDraft(title, "erika", password, "https://a.example", "")

    // Root holds folder "eins" with entry a, folder "zwei" and entry b.
    private val one: UUID
    private val two: UUID
    private val a: UUID
    private val b: UUID
    private val base: Vault

    init {
        var vault = TestVaults.empty()
        one = vault.addFolder(vault.root.uuid, "eins", t0).also { vault = it.first }.second
        two = vault.addFolder(vault.root.uuid, "zwei", t0).also { vault = it.first }.second
        a = vault.addEntry(one, draft("a0", "A"), t0).also { vault = it.first }.second
        b = vault.addEntry(vault.root.uuid, draft("b0", "B"), t0).also { vault = it.first }.second
        base = vault
    }

    private fun Vault.set(id: UUID, password: String, now: Instant) = editEntry(id, entry(id)!!.toDraft().copy(password = password), now)

    private fun diverge(base: Vault? = this.base, local: Vault.() -> Vault = { this }, remote: Vault.() -> Vault = { this }): MergeResult {
        val start = base ?: this.base
        return mergeChecked(start.local(), start.remote(), base)
    }

    private fun mergeChecked(local: Vault, remote: Vault, base: Vault?): MergeResult {
        val result = mergeVaults(local, remote, base)
        checkNothingLost(local, remote, base, result.vault)
        return result
    }

    private fun Entry.allSecrets() = (history + this).map { it.secret }.toSet()

    /** The rule behind everything: no password disappears, unless one side deleted it and the other left it alone. */
    private fun checkNothingLost(local: Vault, remote: Vault, base: Vault?, merged: Vault) {
        val ids = merged.allEntries().map { it.uuid } + merged.allFolders().map { it.uuid }
        assertEquals("everything is reachable exactly once", ids.size, ids.toSet().size)
        val tombstones = merged.db.content.deletedObjects.map { it.id }
        assertEquals("nothing is both there and deleted", emptySet<UUID>(), ids.toSet() intersect tombstones.toSet())
        assertEquals(tombstones.size, tombstones.toSet().size)
        for ((side, other) in listOf(local to remote, remote to local)) for (entry in side.allEntries()) {
            val kept = merged.entry(entry.uuid)
            if (kept != null) {
                assertTrue("a version is missing", kept.allSecrets().containsAll(entry.allSecrets()))
            } else {
                assertNull(other.entry(entry.uuid))
                assertTrue(other.db.content.deletedObjects.any { it.id == entry.uuid })
                assertEquals("only an untouched entry may go", base?.entry(entry.uuid)?.allSecrets(), entry.allSecrets())
            }
        }
    }

    private fun MergeResult.kinds() = notices.map { it.kind to it.entryId }

    @Test fun identicalVaultsStayIdentical() {
        for (vault in listOf(base, TestVaults.open("keepassxc"), TestVaults.open("v3"))) for (known in listOf(vault, null)) {
            val result = mergeVaults(vault, vault, known)
            assertEquals(vault.dump(), result.vault.dump())
            assertEquals(emptyList<MergeNotice>(), result.notices)
        }
    }

    @Test fun changesToDifferentEntriesAreBothKept() {
        val result = diverge(local = { set(a, "a1", t10) }, remote = { set(b, "b1", t11) })
        assertEquals("a1", result.vault.entry(a)!!.secret)
        assertEquals("b1", result.vault.entry(b)!!.secret)
        assertEquals(emptyList<MergeNotice>(), result.notices)
    }

    @Test fun newEntriesFromBothSidesAreKept() {
        val result = diverge(
            local = { addEntry(one, draft("neu lokal", "L"), t10).first }, remote = { addEntry(two, draft("neu fern", "R"), t10).first },
        )
        assertEquals(setOf("a0", "b0", "neu lokal", "neu fern"), result.vault.allEntries().map { it.secret }.toSet())
        assertEquals(emptyList<MergeNotice>(), result.notices)
    }

    @Test fun newerEditWinsOlderGoesToHistory() {
        for ((localTime, remoteTime, winner) in listOf(Triple(t10, t11, "fern"), Triple(t11, t10, "lokal"))) {
            val result = diverge(local = { set(a, "lokal", localTime) }, remote = { set(a, "fern", remoteTime) })
            val entry = result.vault.entry(a)!!
            assertEquals(winner, entry.secret)
            assertEquals(listOf("a0", if (winner == "fern") "lokal" else "fern"), entry.history.map { it.secret })
            assertEquals(listOf(NoticeKind.EDITED_ON_BOTH to a), result.kinds())
            assertEquals("A", result.notices.single().title)
        }
    }

    @Test fun oneSidedEditGivesNoNotice() {
        for (result in listOf(diverge(local = { set(a, "a1", t10) }), diverge(remote = { set(a, "a1", t10) }))) {
            assertEquals("a1", result.vault.entry(a)!!.secret)
            assertEquals(listOf("a0"), result.vault.entry(a)!!.history.map { it.secret })
            assertEquals(emptyList<MergeNotice>(), result.notices)
        }
    }

    /** The clock of one device may be wrong. Then the time says nothing about which version is the edited one. */
    @Test fun oneSidedEditWinsEvenIfItsClockIsSlow() {
        val early = t0.minusSeconds(3600)
        for (result in listOf(diverge(local = { set(a, "a1", early) }), diverge(remote = { set(a, "a1", early) }))) {
            assertEquals("a1", result.vault.entry(a)!!.secret)
        }
    }

    /** The cloud folder went back to an older file. That is no edit. */
    @Test fun staleFileDoesNotRevertAnEdit() {
        val newer = base.set(a, "a1", t10)
        for (result in listOf(mergeChecked(newer, base, newer), mergeChecked(base, newer, newer))) {
            assertEquals("a1", result.vault.entry(a)!!.secret)
            assertEquals(emptyList<MergeNotice>(), result.notices)
        }
    }

    @Test fun editsInTheSameSecondKeepBothVersions() {
        val result = diverge(local = { set(a, "lokal", t10) }, remote = { set(a, "fern", t10) })
        assertEquals("lokal", result.vault.entry(a)!!.secret)
        assertTrue("fern" in result.vault.entry(a)!!.history.map { it.secret })
        // Also in the very second of the last common version.
        val again = diverge(local = { set(a, "lokal", t0) }, remote = { set(a, "fern", t0) })
        assertEquals(setOf("a0", "lokal", "fern"), again.vault.entry(a)!!.allSecrets())
    }

    @Test fun sameEditOnBothSidesIsNoConflict() {
        val result = diverge(local = { set(a, "gleich", t10) }, remote = { set(a, "gleich", t10) })
        assertEquals(emptyList<MergeNotice>(), result.notices)
        assertEquals(listOf("a0"), result.vault.entry(a)!!.history.map { it.secret })
    }

    @Test fun unknownBaseStillReportsConflicts() {
        val conflict = mergeChecked(base.set(a, "lokal", t10), base.set(a, "fern", t11), null)
        assertEquals(listOf(NoticeKind.EDITED_ON_BOTH to a), conflict.kinds())
        val oneSided = mergeChecked(base.set(a, "lokal", t10), base, null)
        assertEquals(emptyList<MergeNotice>(), oneSided.notices)
    }

    @Test fun unchangedEntryStaysDeleted() {
        for (result in listOf(diverge(local = { deleteEntryForever(a, t10) }), diverge(remote = { deleteEntryForever(a, t10) }))) {
            assertNull(result.vault.entry(a))
            assertEquals(listOf(a), result.vault.db.content.deletedObjects.map { it.id })
            assertEquals(emptyList<MergeNotice>(), result.notices)
        }
    }

    @Test fun editBeatsLaterDeletion() {
        val result = diverge(local = { set(a, "a1", t10) }, remote = { deleteEntryForever(a, t11) })
        assertEquals("a1", result.vault.entry(a)!!.secret)
        assertEquals(one, result.vault.folderOf(a)!!.uuid)
        assertEquals(listOf(NoticeKind.KEPT_DESPITE_DELETION to a), result.kinds())
    }

    @Test fun editBeatsEarlierDeletion() {
        val result = diverge(local = { deleteEntryForever(a, t10) }, remote = { set(a, "a1", t11) })
        assertEquals("a1", result.vault.entry(a)!!.secret)
        assertEquals(listOf(NoticeKind.KEPT_DESPITE_DELETION to a), result.kinds())
    }

    @Test fun deletionWithoutBaseKeepsEntry() {
        val result = mergeChecked(base.deleteEntryForever(a, t11), base, null)
        assertEquals("a0", result.vault.entry(a)!!.secret)
        assertEquals(listOf(NoticeKind.KEPT_DESPITE_DELETION to a), result.kinds())
    }

    /** One side takes the entry out of the recycle bin, the other empties the bin. */
    @Test fun restoringBeatsEmptyingTheBin() {
        val binned = base.recycleEntry(a, t0)
        val result = diverge(binned, local = { restoreEntry(a, t10) }, remote = { emptyRecycleBin(t11) })
        assertEquals("a0", result.vault.entry(a)!!.secret)
        assertTrue(!result.vault.isInRecycleBin(a))
        // Recycling is no reason to keep it, both sides wanted it gone.
        assertNull(diverge(local = { recycleEntry(a, t10) }, remote = { deleteEntryForever(a, t11) }).vault.entry(a))
    }

    @Test fun missingWithoutTombstoneIsKept() {
        val without = base.with(base.db.modifyContent { copy(group = group.copy(entries = emptyList())) })
        assertEquals("b0", mergeChecked(without, base, base).vault.entry(b)!!.secret)
        assertEquals("b0", mergeChecked(base, without, base).vault.entry(b)!!.secret)
    }

    @Test fun moveAndEditAreCombined() {
        val result = diverge(local = { set(a, "a1", t10) }, remote = { moveEntry(a, two, t11) })
        assertEquals("a1", result.vault.entry(a)!!.secret)
        assertEquals(two, result.vault.folderOf(a)!!.uuid)
        assertEquals(emptyList<MergeNotice>(), result.notices)
        val other = diverge(local = { moveEntry(a, two, t10) }, remote = { set(a, "a1", t11) })
        assertEquals(two, other.vault.folderOf(a)!!.uuid)
        assertEquals("a1", other.vault.entry(a)!!.secret)
    }

    @Test fun newerMoveWins() =
        assertEquals(two, diverge(local = { moveEntry(a, two, t11) }, remote = { moveEntry(a, root.uuid, t10) }).vault.folderOf(a)!!.uuid)

    @Test fun editedEntryInRecycleBinKeepsTheEdit() {
        val result = diverge(local = { recycleEntry(a, t10) }, remote = { set(a, "a1", t11) })
        assertTrue(result.vault.isInRecycleBin(a))
        assertEquals("a1", result.vault.entry(a)!!.secret)
    }

    @Test fun deletedFolderWithNewEntryStays() {
        val result = diverge(
            local = { addEntry(one, draft("neu"), t10).first }, remote = { recycleFolder(one, t10).emptyRecycleBin(t11) },
        )
        val folder = result.vault.allFolders().single { it.name == "eins" }
        assertEquals(listOf("neu"), folder.entries.map { it.secret })
        assertEquals(result.vault.root.uuid, result.vault.parentOf(folder.uuid)?.uuid)
        assertNull("the unchanged entry stays deleted", result.vault.entry(a))
    }

    @Test fun deletedEmptyFolderStaysDeleted() {
        val result = diverge(remote = { recycleFolder(two, t10).emptyRecycleBin(t11) })
        assertNull(result.vault.folder(two))
    }

    @Test fun folderNameAndPlaceAreCombined() {
        val result = diverge(local = { renameFolder(one, "neu", t10) }, remote = { moveFolder(one, two, t11) })
        assertEquals("neu", result.vault.folder(one)!!.name)
        assertEquals(two, result.vault.parentOf(one)!!.uuid)
        assertEquals(one, result.vault.folderOf(a)!!.uuid)
    }

    @Test fun foldersMovedIntoEachOther() {
        for ((localTime, remoteTime) in listOf(t10 to t11, t11 to t10)) {
            val result = diverge(local = { moveFolder(one, two, localTime) }, remote = { moveFolder(two, one, remoteTime) })
            assertEquals(two, result.vault.parentOf(one)!!.uuid)
            assertEquals(result.vault.root.uuid, result.vault.parentOf(two)!!.uuid)
            assertEquals(one, result.vault.folderOf(a)!!.uuid)
        }
    }

    @Test fun twoRecycleBinsBecomeOne() {
        val result = diverge(local = { recycleEntry(a, t10) }, remote = { recycleEntry(b, t11) })
        assertTrue(result.vault.isInRecycleBin(a) && result.vault.isInRecycleBin(b))
        assertEquals(1, result.vault.allFolders().count { it.name == "Recycle Bin" })
        assertEquals(listOf(a, b).toSet(), result.vault.folder(result.vault.recycleBinId!!)!!.entries.map { it.uuid }.toSet())
    }

    private fun Vault.attach(id: UUID, name: String, content: ByteArray, compressed: Boolean = false): Vault {
        val data = BinaryData.Uncompressed(false, content).let { if (compressed) it.toCompressed() else it }
        val db = db.modifyBinaries { it + (data.hash to data) }
        fun Group.attach(): Group = copy(
            entries = entries.map { if (it.uuid == id) it.copy(binaries = it.binaries + BinaryReference(data.hash, name)) else it },
            groups = groups.map { it.attach() },
        )
        return with(db.modifyContent { copy(group = group.attach()) })
    }

    private fun Vault.attachment(id: UUID): ByteArray = db.binaries.getValue(entry(id)!!.binaries.single().hash).getContent()

    @Test fun attachmentsFromBothSidesOpen() {
        val result = TestVaults.reopen(diverge(local = { attach(a, "a.txt", byteArrayOf(1)) }, remote = { attach(b, "b.txt", byteArrayOf(2)) }).vault)
        assertArrayEquals(byteArrayOf(1), result.attachment(a))
        assertArrayEquals(byteArrayOf(2), result.attachment(b))
    }

    /** Someone may convert the vault to the newer format on the computer. The old one stores attachments compressed. */
    @Test fun attachmentsSurviveMixedFormats() {
        val old = base.with(KeePassDatabase.Ver3x.create("x", Meta(), base.credentials).copy(content = base.db.content))
        val local = old.set(a, "a1", t10).attach(a, "a.txt", ByteArray(99) { 7 }, compressed = true)
        for ((x, y) in listOf(local to base, base to local)) {
            assertArrayEquals(ByteArray(99) { 7 }, TestVaults.reopen(mergeChecked(x, y, null).vault).let { v -> v.attachment(a) })
        }
    }

    private fun Vault.changePassword(password: String, now: Instant): Vault {
        val db = db as KeePassDatabase.Ver4x
        val content = db.content.copy(meta = db.content.meta.copy(masterKeyChanged = now))
        return with(db.copy(credentials = VaultCodec.credentials(password), content = content))
    }

    @Test fun newMasterPasswordWins() {
        for (result in listOf(diverge(remote = { changePassword("neu", t10) }), diverge(local = { changePassword("neu", t10) }))) {
            assertNotNull(VaultCodec.decode(VaultCodec.encode(result.vault), VaultCodec.credentials("neu")).entry(a))
        }
    }

    @Test fun fasterUnlockSurvivesMerge() {
        fun Vault.kdf() = (db as KeePassDatabase.Ver4x).header.kdfParameters
        val slow = TestVaults.empty().let { v ->
            val db = v.db as KeePassDatabase.Ver4x
            v.with(db.copy(header = db.header.copy(kdfParameters = eu.clearpass.app.vault.KdfTuning.newParameters(40))))
        }.asState()
        val fast = slow.withFasterUnlock(3)
        assertEquals(fast.kdf(), mergeVaults(fast, slow, slow).vault.kdf())
        assertEquals(fast.kdf(), mergeVaults(slow, fast, slow).vault.kdf())
    }

    @Test fun vaultSettingsMergeByField() {
        fun Vault.meta(block: Meta.() -> Meta) = with(db.modifyContent { copy(meta = meta.block()) })
        val meta = diverge(
            local = { meta { copy(name = "lokal", nameChanged = t10, historyMaxItems = 3, settingsChanged = t11) } },
            remote = { meta { copy(name = "fern", nameChanged = t11, description = "neu", descriptionChanged = t10) } },
        ).vault.db.content.meta
        assertEquals("fern", meta.name)
        assertEquals("neu", meta.description)
        assertEquals(3, meta.historyMaxItems)
    }

    @Test fun differentRootsBecomeOne() {
        fun Vault.otherRoot() = with(db.modifyContent { copy(group = group.copy(uuid = UUID.randomUUID())) })
        val remote = base.otherRoot().addEntryToRoot("neu")
        val result = mergeChecked(base.set(b, "b1", t10), remote, base)
        assertEquals(setOf("b1", "neu"), result.vault.root.entries.map { it.secret }.toSet())
        assertEquals(3, result.vault.allFolders().size)
        assertEquals(base.root.uuid, result.vault.root.uuid)
    }

    private fun Vault.addEntryToRoot(password: String) = addEntry(root.uuid, draft(password), t10).first

    /** A damaged file may use one id twice. Both entries must survive. */
    @Test fun duplicateIdsAreBothKept() {
        val twice = base.with(base.db.modifyContent { copy(group = group.copy(entries = group.entries + base.set(b, "zwilling", t10).entry(b)!!.copy(history = emptyList()))) })
        val result = mergeVaults(twice, base, base).vault
        assertTrue(result.allEntries().map { it.secret }.containsAll(listOf("a0", "b0", "zwilling")))
        assertEquals(3, result.allEntries().map { it.uuid }.toSet().size)
    }

    @Test fun unknownElementsAreCombined() {
        val local = Vault(base.db, setOf("Entry/X"))
        assertEquals(setOf("Entry/X", "Group/Y"), mergeVaults(local, Vault(base.db, setOf("Group/Y")), base).vault.unknownElements)
    }

    @Test fun mergeTwiceChangesNothingMore() {
        val local = base.set(a, "lokal", t10).recycleEntry(b, t10).renameFolder(one, "neu", t11)
        val remote = base.set(a, "fern", t11).moveFolder(two, one, t10).recycleEntry(a, t11).deleteEntryForever(b, t11)
        val once = mergeChecked(local, remote, base).vault
        assertEquals(once.dump(), mergeChecked(once, remote, base).vault.dump())
    }

    @Test fun mergedVaultSurvivesSaving() {
        val original = TestVaults.open("keepassxc")
        val ids = original.allEntries().map { it.uuid }
        val merged = mergeChecked(original.set(ids[0], "x", t10), original.set(ids[0], "y", t11).recycleEntry(ids[1], t11), original).vault
        assertEquals(merged.dump(), TestVaults.reopen(merged).dump())
    }

    @Test fun randomEditsNeverLosePasswords() {
        for (seed in 1..3000) {
            val random = Random(seed)
            var counter = 0
            fun edit(vault: Vault): Vault {
                val now = t0.plusSeconds(random.nextLong(0, 6))
                val entry = vault.allEntries().randomOrNull(random)?.uuid
                val folder = vault.allFolders().random(random).uuid
                val target = vault.allFolders().random(random).uuid
                val password = "p$seed-${counter++}"
                return try {
                    when (random.nextInt(12)) {
                        0, 1 -> vault.addEntry(folder, draft(password), now).first
                        2, 3, 4 -> if (entry == null) vault else vault.set(entry, password, now)
                        5 -> if (entry == null) vault else vault.moveEntry(entry, folder, now)
                        6 -> if (entry == null) vault else vault.recycleEntry(entry, now)
                        7 -> if (entry == null) vault else if (random.nextBoolean()) vault.deleteEntryForever(entry, now) else vault.restoreEntry(entry, now)
                        8 -> vault.addFolder(folder, "f$counter", now).first
                        9 -> vault.moveFolder(folder, target, now)
                        10 -> if (random.nextBoolean()) vault.recycleFolder(folder, now) else vault.emptyRecycleBin(now)
                        else -> if (entry == null || vault.entry(entry)!!.history.isEmpty()) vault else vault.restoreVersion(entry, 0, now)
                    }
                } catch (_: IllegalArgumentException) {
                    vault // Not every random move is allowed.
                }
            }
            fun Vault.edits(count: Int) = (1..count).fold(this) { vault, _ -> edit(vault) }
            val start = base.edits(random.nextInt(0, 8))
            val local = start.edits(random.nextInt(1, 11))
            val remote = start.edits(random.nextInt(1, 11))
            try {
                val merged = mergeChecked(local, remote, start).vault
                // Folders that were moved into each other may settle in another place the second time. Nothing else may change.
                fun Vault.settled() = dump().filterNot { it.startsWith("folder ") }.toSet()
                val again = mergeChecked(merged, remote, start).vault.settled()
                val once = merged.settled()
                assertEquals("merging twice", (once - again).joinToString("\n"), (again - once).joinToString("\n"))
                mergeChecked(local, remote, null)
            } catch (e: Throwable) {
                throw AssertionError("seed $seed: ${e.message}", e)
            }
        }
    }
}
