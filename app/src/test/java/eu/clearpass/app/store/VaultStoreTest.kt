package eu.clearpass.app.store

import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.dump
import eu.clearpass.app.merge.NoticeKind
import eu.clearpass.app.merge.mergeVaults
import eu.clearpass.app.secret
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.OpenError
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.VaultException
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.editEntry
import eu.clearpass.app.vault.toDraft
import java.io.File
import java.io.IOException
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.rules.Timeout

class VaultStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** A store that waits for itself cannot be cancelled. Unlocking takes much longer in an emulator. */
    @get:Rule val timeout: Timeout = Timeout.seconds(if (System.getProperty("java.vm.name") == "Dalvik") 900 else 120)

    private val t0 = Instant.parse("2027-01-02T09:00:00Z")
    private val t1 = t0.plusSeconds(60)
    private val t2 = t0.plusSeconds(120)
    private val clock = Clock.fixed(t0, ZoneOffset.UTC)
    private val storage by lazy { VaultStorage(File(folder.root, "vault")) }

    private val a: UUID
    private val b: UUID
    private val initial: Vault

    init {
        var vault = TestVaults.empty()
        a = vault.addEntry(vault.root.uuid, EntryDraft("A", "", "a0", "", ""), t0).also { vault = it.first }.second
        b = vault.addEntry(vault.root.uuid, EntryDraft("B", "", "b0", "", ""), t0).also { vault = it.first }.second
        initial = vault
    }

    private val file = FakeVaultFile(VaultCodec.encode(initial))
    private val store by lazy { VaultStore(file, storage, clock) }

    private fun Vault.set(id: UUID, password: String, now: Instant = t1) = editEntry(id, entry(id)!!.toDraft().copy(password = password), now)

    private fun decode(bytes: ByteArray, password: String = TestVaults.PASSWORD) = VaultCodec.decode(bytes, VaultCodec.credentials(password))

    /** What another device does to the file. */
    private fun onComputer(password: String = TestVaults.PASSWORD, edit: Vault.() -> Vault) {
        file.content = VaultCodec.encode(decode(file.content, password).edit())
    }

    private fun Vault.changePassword(password: String): Vault {
        val db = db as app.keemobile.kotpass.database.KeePassDatabase.Ver4x
        val meta = db.content.meta.copy(masterKeyChanged = t0.plusSeconds(9_000_000))
        return with(db.copy(credentials = VaultCodec.credentials(password), content = db.content.copy(meta = meta)))
    }

    private fun Vault.secrets() = allEntries().associate { it.uuid to it.secret }

    private suspend fun VaultStore.open() = open(TestVaults.PASSWORD)

    private fun restarted() = VaultStore(file, storage, clock)

    private fun SaveResult.reason() = (this as SaveResult.KeptOnDevice).reason

    private fun SaveResult.saved() = (this as SaveResult.Saved)

    private fun test(block: suspend () -> Unit) = runBlocking { block() }

    @Test fun plainSaveWritesAndBacksUpPreviousFile() = test {
        val before = file.content
        val opened = store.open()
        assertFalse(opened.offline || opened.needsSave || opened.pendingNeedsOldPassword)
        val saved = store.save(opened.vault.set(a, "a1")).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
        assertEquals("a1", saved.vault.entry(a)!!.secret)
        assertEquals(emptyList<Any>(), saved.notices)
        assertArrayEquals(before, storage.backups().single().file.readBytes())
        assertArrayEquals(file.content, storage.base)
        assertNull(storage.pending)
        // And again from the returned vault.
        store.save(saved.vault.set(a, "a2", t2)).saved()
        assertEquals(listOf("a0", "a1"), decode(file.content).entry(a)!!.history.map { it.secret })
    }

    @Test fun wrongPasswordAndUnreachableFileAreReported() = test {
        assertSame(OpenError.WrongPasswordOrDamaged, assertThrows(VaultException::class.java) { runBlocking { store.open("falsch") } }.error)
        file.offline = true
        assertThrows(IOException::class.java) { runBlocking { store.open() } }
    }

    @Test fun savingBeforeOpeningIsRefused() {
        assertThrows(IllegalStateException::class.java) { runBlocking { store.save(initial) } }
    }

    @Test fun changedFileIsMerged() = test {
        val vault = store.open().vault
        onComputer { set(b, "b1") }
        val other = file.content
        val result = store.save(vault.set(a, "a1")).saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content).secrets())
        assertEquals(result.vault.dump(), decode(file.content).dump())
        val backups = storage.backups().map { it.file.readBytes() }
        assertTrue(backups.any { it.contentEquals(other) })
        assertTrue(backups.any { decode(it).secrets() == mapOf(a to "a1", b to "b0") })
    }

    @Test fun conflictIsReported() = test {
        val vault = store.open().vault
        onComputer { set(a, "fern", t2) }
        val result = store.save(vault.set(a, "lokal", t1)).saved()
        assertEquals(listOf(NoticeKind.EDITED_ON_BOTH), result.notices.map { it.kind })
        assertEquals("fern", result.vault.entry(a)!!.secret)
        assertTrue("lokal" in result.vault.entry(a)!!.history.map { it.secret })
    }

    @Test fun offlineSaveSurvivesRestart() = test {
        val vault = store.open().vault
        file.offline = true
        assertEquals(KeepReason.UNREACHABLE, store.save(vault.set(a, "a1")).reason())
        file.offline = false
        val again = restarted()
        val opened = again.open()
        assertEquals("a1", opened.vault.entry(a)!!.secret)
        assertTrue(opened.needsSave)
        assertEquals("a0", decode(file.content).entry(a)!!.secret)
        again.save(opened.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
        assertFalse(restarted().open().needsSave)
    }

    @Test fun offlineOpenUsesLastKnownState() = test {
        store.open()
        file.offline = true
        val opened = restarted().open()
        assertTrue(opened.offline)
        assertFalse(opened.needsSave)
        assertEquals("a0", opened.vault.entry(a)!!.secret)
        val again = restarted()
        again.save(again.open().vault.set(a, "a1"))
        val pending = restarted().open()
        assertEquals("a1", pending.vault.entry(a)!!.secret)
        assertTrue(pending.offline && pending.needsSave)
    }

    @Test fun offlineEditsMergeWithChangesMadeMeanwhile() = test {
        store.open()
        file.offline = true
        val phone = restarted()
        phone.save(phone.open().vault.set(a, "a1"))
        file.offline = false
        onComputer { set(b, "b1").deleteEntryForever(a, t2) }
        val opened = restarted().open()
        assertEquals(mapOf(a to "a1", b to "b1"), opened.vault.secrets())
        assertEquals(listOf(NoticeKind.KEPT_DESPITE_DELETION), opened.notices.map { it.kind })
    }

    @Test fun truncatedWriteIsNoticed() = test {
        val vault = store.open().vault
        file.arriving = { it.copyOf(it.size / 2) }
        val kept = store.save(vault.set(a, "a1")) as SaveResult.KeptOnDevice
        assertEquals(KeepReason.WRITE_NOT_CONFIRMED, kept.reason)
        assertNotNull(storage.pending)
        file.arriving = { it }
        store.save(kept.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    /** The app dies while writing, so the cloud folder holds the first half of what clearpass wrote itself. */
    @Test fun truncatedWriteIsRepairedAfterRestart() = test {
        val vault = store.open().vault
        file.arriving = { it.copyOf(it.size / 2) }
        store.save(vault.set(a, "a1"))
        file.arriving = { it }
        val again = restarted()
        val opened = again.open()
        assertEquals("a1", opened.vault.entry(a)!!.secret)
        assertTrue(opened.needsSave)
        again.save(opened.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    /** Writing empties the file first. If it stops right there, the empty file is our own doing. */
    @Test fun writeThatLeftNothingIsRepaired() = test {
        val vault = store.open().vault
        file.arriving = { ByteArray(0) }
        val kept = store.save(vault.set(a, "a1")) as SaveResult.KeptOnDevice
        file.arriving = { it }
        store.save(kept.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    @Test fun writeThatArrivedAfterAllIsRecognized() = test {
        val vault = store.open().vault
        var reads = 0
        file.beforeRead = { reads++; if (file.writes == 1) file.offline = true }
        assertEquals(KeepReason.WRITE_NOT_CONFIRMED, store.save(vault.set(a, "a1")).reason())
        file.beforeRead = {}
        file.offline = false
        val opened = restarted().open()
        assertFalse(opened.needsSave)
        assertEquals("a1", opened.vault.entry(a)!!.secret)
        assertNull(storage.pending)
    }

    @Test fun emptyRemoteFileIsNotOverwritten() = test {
        val vault = store.open().vault.set(a, "a1")
        val good = file.content
        file.content = ByteArray(0)
        assertEquals(KeepReason.REMOTE_DAMAGED, store.save(vault).reason())
        assertEquals(0, file.content.size)
        file.content = good.copyOf(good.size / 2)
        assertTrue(store.save(vault) is SaveResult.KeptOnDevice)
        assertEquals(good.size / 2, file.content.size)
        assertEquals(0, file.writes)
        assertEquals("a1", decode(storage.pending!!).entry(a)!!.secret)
        // Once the file is back, everything arrives.
        file.content = good
        store.save(vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    @Test fun emptyFileOpensLastKnownState() = test {
        store.open()
        file.content = ByteArray(0)
        val opened = restarted().open()
        assertTrue(opened.offline)
        assertEquals("a0", opened.vault.entry(a)!!.secret)
    }

    /** Repeated failures must not push the good copies out. */
    @Test fun damagedFilesAreNotBackedUp() = test {
        val vault = store.open().vault.set(a, "a1")
        val good = file.content
        repeat(12) {
            file.content = good.copyOf(good.size / 2 - it)
            store.save(vault)
        }
        assertEquals(emptyList<BackupCopy>(), storage.backups())
    }

    @Test fun changedMasterPasswordKeepsEdits() = test {
        val vault = store.open().vault
        onComputer { set(b, "b1").changePassword("neu") }
        val untouched = file.content
        val kept = store.save(vault.set(a, "a1")) as SaveResult.KeptOnDevice
        assertEquals(KeepReason.REMOTE_PASSWORD_CHANGED, kept.reason)
        assertArrayEquals(untouched, file.content)
        assertEquals(KeepReason.REMOTE_PASSWORD_CHANGED, store.saveWithNewPassword(kept.vault, "falsch").reason())
        val saved = store.saveWithNewPassword(kept.vault, "neu").saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content, "neu").secrets())
        // From now on the new password is the normal one.
        store.save(saved.vault.set(a, "a2", t2)).saved()
        assertEquals("a2", decode(file.content, "neu").entry(a)!!.secret)
    }

    @Test fun oldPendingSurvivesPasswordChangeAndRestart() = test {
        val vault = store.open().vault
        file.offline = true
        store.save(vault.set(a, "a1"))
        file.offline = false
        onComputer { set(b, "b1").changePassword("neu") }
        val again = restarted()
        val opened = again.open("neu")
        assertTrue(opened.pendingNeedsOldPassword)
        assertEquals("a0", opened.vault.entry(a)!!.secret)
        assertThrows(IllegalStateException::class.java) { runBlocking { again.save(opened.vault) } }
        assertThrows(VaultException::class.java) { runBlocking { again.recoverPending(opened.vault, "falsch") } }
        val recovered = again.recoverPending(opened.vault, TestVaults.PASSWORD)
        assertTrue(recovered.needsSave)
        assertEquals(mapOf(a to "a1", b to "b1"), recovered.vault.secrets())
        again.save(recovered.vault).saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content, "neu").secrets())
    }

    @Test fun pendingCanBeDiscarded() = test {
        val vault = store.open().vault
        file.offline = true
        store.save(vault.set(a, "a1"))
        file.offline = false
        onComputer { set(b, "b1").changePassword("neu") }
        val again = restarted()
        val opened = again.open("neu")
        again.discardPending()
        assertNull(storage.pending)
        assertTrue(storage.backups().any { decode(it.file.readBytes()).entry(a)!!.secret == "a1" })
        assertEquals(emptyList<Any>(), again.save(opened.vault.set(b, "b2", t2)).saved().notices)
        assertEquals(mapOf(a to "a0", b to "b2"), decode(file.content, "neu").secrets())
    }

    @Test fun crashBetweenOpenAndSaveKeepsBase() = test {
        val vault = store.open().vault
        file.offline = true
        store.save(vault.deleteEntryForever(a, t1).set(b, "b1"))
        file.offline = false
        val first = restarted().open()
        val second = restarted().open()
        assertEquals(first.vault.dump(), second.vault.dump())
        assertNull(second.vault.entry(a))
        val last = restarted()
        last.save(last.open().vault).saved()
        assertEquals(mapOf(b to "b1"), decode(file.content).secrets())
    }

    @Test fun changeDuringSaveIsMergedToo() = test {
        val vault = store.open().vault
        val start = file.reads
        file.beforeRead = { if (it == start + 2) onComputer { set(b, "b1") } }
        store.save(vault.set(a, "a1")).saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content).secrets())
        assertEquals(1, file.writes)
    }

    @Test fun endlessChangesGiveUp() = test {
        val vault = store.open().vault
        val start = file.reads
        file.beforeRead = { read -> onComputer { set(b, "b$read", t1.plusSeconds(read.toLong())) } }
        assertEquals(KeepReason.STILL_CHANGING, store.save(vault.set(a, "a1")).reason())
        assertEquals(6, file.reads - start)
        assertEquals(0, file.writes)
        assertEquals("a1", decode(storage.pending!!).entry(a)!!.secret)
    }

    @Test fun failedMergeLeavesFileAlone() = test {
        val broken = VaultStore(file, storage, clock, Dispatchers.IO) { _, _, _ -> error("bug") }
        val vault = broken.open().vault
        onComputer { set(b, "b1") }
        val other = file.content
        val kept = broken.save(vault.set(a, "a1")) as SaveResult.KeptOnDevice
        assertEquals(KeepReason.MERGE_FAILED, kept.reason)
        assertEquals("a1", kept.vault.entry(a)!!.secret)
        assertArrayEquals(other, file.content)
        assertTrue(storage.backups().any { decode(it.file.readBytes()).entry(a)!!.secret == "a1" })
        assertNotNull(storage.pending)
        // A later version of the app can merge and picks the changes up.
        assertEquals(mapOf(a to "a1", b to "b1"), restarted().open().vault.secrets())
    }

    @Test fun unknownDataNeedsConsent() = test {
        file.content = TestVaults.bytes("unknown-xml")
        val original = file.content
        val opened = store.open()
        val id = opened.vault.allEntries().first().uuid
        val edited = opened.vault.set(id, "neu", t2)
        val kept = store.save(edited) as SaveResult.KeptOnDevice
        assertEquals(KeepReason.UNKNOWN_DATA, kept.reason)
        assertArrayEquals(original, file.content)
        assertNull(storage.pending)
        val saved = store.save(kept.vault, acceptUnknownLoss = true).saved()
        assertEquals(emptySet<String>(), saved.vault.unknownElements)
        assertEquals("neu", decode(file.content).entry(id)!!.secret)
        assertArrayEquals(original, storage.backups().single().file.readBytes())
        // Asked once is enough.
        store.save(saved.vault.set(id, "neuer", t2.plusSeconds(1))).saved()
    }

    @Test fun unknownDataFromTheOtherSideNeedsConsentToo() = test {
        file.content = VaultCodec.encode(TestVaults.open("unknown-xml"))
        val vault = store.open().vault
        val id = vault.allEntries().first().uuid
        file.content = TestVaults.bytes("unknown-xml")
        val kept = store.save(vault.set(id, "neu", t2)) as SaveResult.KeptOnDevice
        assertEquals(KeepReason.UNKNOWN_DATA, kept.reason)
        assertEquals(setOf("Entry/UnbekanntesFeld"), kept.vault.unknownElements)
        assertEquals(0, file.writes)
        store.save(kept.vault, acceptUnknownLoss = true).saved()
        assertEquals("neu", decode(file.content).entry(id)!!.secret)
    }

    @Test fun parallelSavesDoNotLoseEdits() = test {
        val vault = store.open().vault
        val results = kotlinx.coroutines.coroutineScope {
            listOf(async(Dispatchers.Default) { store.save(vault.set(a, "a1")) }, async(Dispatchers.Default) { store.save(vault.set(b, "b1")) }).awaitAll()
        }
        assertTrue(results.all { it is SaveResult.Saved })
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content).secrets())
    }

    @Test fun offlineSavesFromTheSameStateAddUp() = test {
        val vault = store.open().vault
        file.offline = true
        store.save(vault.set(a, "a1"))
        store.save(vault.set(b, "b1"))
        file.offline = false
        assertEquals(mapOf(a to "a1", b to "b1"), restarted().open().vault.secrets())
    }

    /** The cloud app confirmed the write, but its server did not take it or went back to an older version. */
    @Test fun confirmedSaveThatVanishesIsBroughtBack() = test {
        val old = file.content
        val (vault, c) = store.open().vault.set(a, "a1").addEntry(initial.root.uuid, EntryDraft("C", "", "c0", "", ""), t1)
        store.save(vault).saved()
        file.content = old
        val again = restarted()
        val opened = again.open()
        assertEquals(mapOf(a to "a1", b to "b0", c to "c0"), opened.vault.secrets())
        assertTrue(opened.needsSave)
        assertEquals(setOf(a, c), opened.notices.filter { it.kind == NoticeKind.RESTORED_FROM_DEVICE }.map { it.entryId }.toSet())
        // Also if the app is closed again before it saves.
        val third = restarted()
        val reopened = third.open()
        assertEquals("a1", reopened.vault.entry(a)!!.secret)
        third.save(reopened.vault).saved()
        assertEquals(mapOf(a to "a1", b to "b0", c to "c0"), decode(file.content).secrets())
    }

    @Test fun vanishedSaveIsNotRevertedWhileOpen() = test {
        val old = file.content
        val saved = store.save(store.open().vault.set(a, "a1")).saved()
        file.content = old
        store.save(saved.vault.set(b, "b1", t2)).saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content).secrets())
    }

    @Test fun ordinaryChangesOnTheComputerAreNoLoss() = test {
        store.open()
        onComputer { set(b, "b1").deleteEntryForever(a, t2) }
        val opened = restarted().open()
        assertEquals(mapOf(b to "b1"), opened.vault.secrets())
        assertFalse(opened.needsSave)
        assertEquals(emptyList<Any>(), opened.notices)
    }

    @Test fun emptyFileAfterFailedWriteIsNotOurs() = test {
        val vault = store.open().vault
        file.beforeRead = { if (file.writes == 1) file.offline = true }
        val kept = store.save(vault.set(a, "a1")) as SaveResult.KeptOnDevice
        file.beforeRead = {}
        file.offline = false
        file.content = ByteArray(0)
        assertEquals(KeepReason.REMOTE_DAMAGED, store.save(kept.vault).reason())
        assertEquals(0, file.content.size)
    }

    @Test fun secondConflictOnTheSameEntryIsReportedToo() = test {
        store.open()
        file.offline = true
        val phone = restarted()
        phone.save(phone.open().vault.set(a, "handy 1"))
        file.offline = false
        onComputer { set(a, "pc 1", t2) }
        val again = restarted()
        val opened = again.open()
        assertEquals(listOf(NoticeKind.EDITED_ON_BOTH), opened.notices.map { it.kind })
        onComputer { set(a, "pc 2", t2.plusSeconds(20)) }
        val saved = again.save(opened.vault.set(a, "handy 2", t2.plusSeconds(10))).saved()
        assertEquals("pc 2", saved.vault.entry(a)!!.secret)
        assertEquals(listOf(NoticeKind.EDITED_ON_BOTH), saved.notices.map { it.kind })
    }

    @Test fun halfFileOpensLastKnownStateAndCanBeReplaced() = test {
        store.open()
        val half = file.content.copyOf(file.content.size / 2)
        file.content = half
        val again = restarted()
        val opened = again.open()
        assertTrue(opened.fileUnreadable)
        assertEquals("a0", opened.vault.entry(a)!!.secret)
        val kept = again.save(opened.vault.set(a, "a1")) as SaveResult.KeptOnDevice
        assertArrayEquals(half, file.content)
        again.replaceUnreadableFile(kept.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
        assertTrue(storage.backups().any { it.file.readBytes().contentEquals(half) })
    }

    /** The app died right after emptying the file, before anything was written. */
    @Test fun emptiedFileCanBeReplaced() = test {
        val vault = store.open().vault
        file.content = ByteArray(100)
        val kept = store.save(vault.set(a, "a1")) as SaveResult.KeptOnDevice
        assertEquals(KeepReason.REMOTE_DAMAGED, kept.reason)
        store.replaceUnreadableFile(kept.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    @Test fun replacingAReadableFileStillMerges() = test {
        val vault = store.open().vault
        onComputer { set(b, "b1") }
        store.replaceUnreadableFile(vault.set(a, "a1")).saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content).secrets())
    }

    @Test fun repeatedFailuresDoNotPushBackupsOut() = test {
        val vault = store.open().vault
        storage.addBackup(TestVaults.bytes("v3"), t0.minusSeconds(60))
        onComputer { set(b, "b1") }
        file.arriving = { file.content }
        var next = vault.set(a, "a1")
        repeat(12) { next = store.save(next).vault }
        assertTrue(storage.backups().any { it.file.readBytes().contentEquals(TestVaults.bytes("v3")) })
    }

    @Test fun consentCoversOnlyWhatWasShown() = test {
        val vault = store.open().vault
        file.content = TestVaults.bytes("unknown-xml")
        assertEquals(KeepReason.UNKNOWN_DATA, store.save(vault.set(a, "a1"), acceptUnknownLoss = true).reason())
        assertEquals(0, file.writes)
    }

    /** Everything clearpass keeps on the device is encrypted. */
    @Test fun storedFilesAreVaults() = test {
        val vault = store.open().vault
        file.offline = true
        store.save(vault.set(a, "SehrGeheim"))
        val files = folder.root.walk().filter { it.isFile }.toList()
        assertTrue(files.isNotEmpty())
        for (stored in files) decode(stored.readBytes())
        mergeVaults(vault, vault, vault)
    }

    // Creating a vault

    /** Even without any space left the passwords must be readable. */
    @Test fun opensOnAFullDevice() = test {
        store.open()
        // Nothing can be written there any more.
        assertTrue(File(folder.root, "vault/base.kdbx.tmp").mkdir())
        assertEquals("a0", restarted().open().vault.entry(a)!!.secret)
        onComputer { set(a, "pc") }
        val opened = restarted().open()
        assertFalse(opened.offline)
        assertEquals("pc", opened.vault.entry(a)!!.secret)
    }

    @Test fun createWritesAndOpensAgain() = test {
        file.content = ByteArray(0)
        val saved = store.create(initial).saved()
        assertEquals(initial.secrets(), saved.vault.secrets())
        assertArrayEquals(file.content, storage.base)
        assertNull(storage.pending)
        store.save(saved.vault.set(a, "a1")).saved()
        assertEquals(mapOf(a to "a1", b to "b0"), restarted().open().vault.secrets())
    }

    @Test fun createRefusesFileWithContent() {
        val before = file.content
        assertThrows(FileNotEmptyException::class.java) { runBlocking { store.create(TestVaults.empty()) } }
        assertArrayEquals(before, file.content)
        assertEquals(0, file.writes)
        assertNull(storage.base)
        assertNull(storage.pending)
    }

    @Test fun createOfflineSurvivesRestart() = test {
        file.content = ByteArray(0)
        file.offline = true
        assertEquals(KeepReason.UNREACHABLE, store.create(initial).reason())
        assertEquals("a0", restarted().open().vault.entry(a)!!.secret)
        // Back online, the file is still empty. That is no damage, nothing was ever in it.
        file.offline = false
        val again = restarted()
        val opened = again.open()
        assertTrue(opened.needsSave)
        assertFalse(opened.fileUnreadable)
        again.save(opened.vault).saved()
        assertEquals(initial.secrets(), decode(file.content).secrets())
    }

    // Restoring a backup

    @Test fun restoredFileIsExactlyTheBackup() = test {
        val backup = file.content
        file.content = ByteArray(0)
        val saved = store.restore(backup, TestVaults.PASSWORD).saved()
        assertEquals(initial.secrets(), saved.vault.secrets())
        assertArrayEquals(backup, file.content)
        store.save(saved.vault.set(a, "a1")).saved()
        assertEquals(mapOf(a to "a1", b to "b0"), restarted().open().vault.secrets())
    }

    @Test fun restoringNeverTouchesAFileWithContent() {
        val before = file.content
        val backup = VaultCodec.encode(initial.set(a, "alt"))
        assertThrows(FileNotEmptyException::class.java) { runBlocking { store.restore(backup, TestVaults.PASSWORD) } }
        assertArrayEquals(before, file.content)
        assertEquals(0, file.writes)
        assertNull(storage.pending)
    }

    @Test fun restoringNeedsThePasswordOfThatTime() {
        val backup = file.content
        file.content = ByteArray(0)
        assertThrows(VaultException::class.java) { runBlocking { store.restore(backup, "falsch") } }
        assertEquals(0, file.content.size)
        assertNull(storage.pending)
        // Trying again has to work.
        test { store.restore(backup, TestVaults.PASSWORD).saved() }
    }

    @Test fun restoringOfflineSurvivesARestart() = test {
        val backup = file.content
        file.content = ByteArray(0)
        file.offline = true
        assertEquals(KeepReason.UNREACHABLE, store.restore(backup, TestVaults.PASSWORD).reason())
        file.offline = false
        val again = restarted()
        again.save(again.open().vault).saved()
        assertEquals(initial.secrets(), decode(file.content).secrets())
    }

    @Test fun halfWrittenBackupIsNotCalledSaved() = test {
        val backup = file.content
        file.content = ByteArray(0)
        file.arriving = { it.copyOf(it.size / 2) }
        val kept = store.restore(backup, TestVaults.PASSWORD)
        assertEquals(KeepReason.WRITE_NOT_CONFIRMED, kept.reason())
        file.arriving = { it }
        store.save(kept.vault).saved()
        assertEquals(initial.secrets(), decode(file.content).secrets())
    }

    // Changing the master password

    @Test fun changedPasswordOpensNewAndNotOld() = test {
        val vault = store.open().vault
        val saltsBefore = salts(vault)
        val saved = store.changeMasterPassword(vault.set(a, "a1"), "neu").saved()
        assertEquals("a1", decode(file.content, "neu").entry(a)!!.secret)
        assertThrows(VaultException::class.java) { decode(file.content) }
        assertTrue(store.checkPassword("neu"))
        assertFalse(store.checkPassword(TestVaults.PASSWORD))
        assertFalse(salts(decode(file.content, "neu")) == saltsBefore)
        store.save(saved.vault.set(a, "a2", t2)).saved()
        val again = restarted()
        assertTrue(again.checkPassword("neu"))
        assertFalse(again.checkPassword(TestVaults.PASSWORD))
        assertEquals("a2", again.open("neu").vault.entry(a)!!.secret)
    }

    private fun salts(vault: Vault) =
        ((vault.db as app.keemobile.kotpass.database.KeePassDatabase.Ver4x).header).let { it.masterSeed to (it.kdfParameters as app.keemobile.kotpass.database.header.KdfParameters.Argon2).salt }

    @Test fun passwordChangeMergesRemoteEditFirst() = test {
        val vault = store.open().vault
        onComputer { set(b, "b1") }
        store.changeMasterPassword(vault.set(a, "a1"), "neu").saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content, "neu").secrets())
    }

    @Test fun passwordChangeStartsOverIfTheFileChangesMeanwhile() = test {
        val vault = store.open().vault
        // The first save has written once; the next read is the check right before the new password goes in.
        var once = true
        var readsAfterWrite = 0
        file.beforeRead = { if (file.writes == 1 && ++readsAfterWrite == 2 && once) { once = false; onComputer { set(b, "b1") } } }
        store.changeMasterPassword(vault.set(a, "a1"), "neu").saved()
        assertFalse(once)
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content, "neu").secrets())
    }

    @Test fun passwordChangeOfflineChangesNothing() = test {
        val vault = store.open().vault
        file.offline = true
        assertEquals(KeepReason.UNREACHABLE, store.changeMasterPassword(vault, "neu").reason())
        assertTrue(store.checkPassword(TestVaults.PASSWORD))
        assertEquals("a0", restarted().open().vault.entry(a)!!.secret)
        file.offline = false
        assertEquals("a0", restarted().open().vault.entry(a)!!.secret)
    }

    @Test fun truncatedPasswordChangeLosesNothing() = test {
        val vault = store.open().vault
        file.arriving = { if (file.writes == 2) it.copyOf(it.size / 2) else it }
        val kept = store.changeMasterPassword(vault.set(a, "a1"), "neu") as SaveResult.KeptOnDevice
        assertEquals(KeepReason.WRITE_NOT_CONFIRMED, kept.reason)
        assertTrue(store.checkPassword(TestVaults.PASSWORD))
        // After a restart the old password still opens everything.
        val opened = restarted().open()
        assertEquals("a1", opened.vault.entry(a)!!.secret)
        // Without one the next save simply repairs the file.
        store.save(kept.vault).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    @Test fun unconfirmedPasswordChangeLosesNothing() = test {
        val vault = store.open().vault
        file.beforeRead = { if (file.writes == 2) file.offline = true }
        val kept = store.changeMasterPassword(vault.set(a, "a1"), "neu") as SaveResult.KeptOnDevice
        assertEquals(KeepReason.WRITE_NOT_CONFIRMED, kept.reason)
        file.beforeRead = {}
        file.offline = false

        val withNew = restarted().run { val o = open("neu"); if (o.pendingNeedsOldPassword) recoverPending(o.vault, TestVaults.PASSWORD) else o }
        assertEquals(mapOf(a to "a1", b to "b0"), withNew.vault.secrets())

        val old = restarted()
        val opened = old.open()
        assertEquals(mapOf(a to "a1", b to "b0"), opened.vault.secrets())
        assertEquals(KeepReason.REMOTE_PASSWORD_CHANGED, old.save(opened.vault.set(b, "b1")).reason())
        old.saveWithNewPassword(opened.vault.set(b, "b1"), "neu").saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(file.content, "neu").secrets())
    }

    // Moving to another file

    @Test fun movesToSameVaultAndMerges() = test {
        val vault = store.open().vault.set(a, "a1")
        val old = file.content
        val copy = FakeVaultFile(VaultCodec.encode(decode(file.content).set(b, "b1")))
        assertEquals(FileMatch.SAME, store.moveTo(copy))
        store.save(vault).saved()
        assertEquals(mapOf(a to "a1", b to "b1"), decode(copy.content).secrets())
        assertArrayEquals(old, file.content)
    }

    @Test fun refusesOtherVault() = test {
        val vault = store.open().vault
        val other = TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("X", "", "x", "", ""), t0).first }
        val foreign = FakeVaultFile(VaultCodec.encode(other))
        assertEquals(FileMatch.OTHER_VAULT, store.moveTo(foreign))
        store.save(vault.set(a, "a1")).saved()
        assertEquals(0, foreign.writes)
        assertEquals(mapOf(a to "a1", b to "b0"), decode(file.content).secrets())
    }

    @Test fun moveWithOtherPasswordNeedsIt() = test {
        val vault = store.open().vault
        val copy = FakeVaultFile(VaultCodec.encode(decode(file.content).set(b, "b1").changePassword("neu")))
        assertEquals(FileMatch.UNREADABLE, store.moveTo(copy))
        assertEquals(FileMatch.UNREADABLE, store.moveTo(copy, "falsch"))
        assertEquals(FileMatch.SAME, store.moveTo(copy, "neu"))
        val saved = store.save(vault.set(a, "a1")).saved()
        store.save(saved.vault.set(a, "a2", t2)).saved()
        assertEquals(mapOf(a to "a2", b to "b1"), decode(copy.content, "neu").secrets())
    }

    @Test fun moveToUnreachableFileChangesNothing() = test {
        val vault = store.open().vault
        assertEquals(FileMatch.UNREACHABLE, store.moveTo(FakeVaultFile(file.content).also { it.offline = true }))
        store.save(vault.set(a, "a1")).saved()
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }

    @Test fun lostAccessIsPassedOn() = test {
        assertFalse(store.fileAccessLost)
        file.accessLost = true
        assertTrue(store.fileAccessLost)
    }

    // Closing

    @Test fun closeForgetsAndSaveIsRefused() = test {
        val vault = store.open().vault
        store.close()
        assertThrows(IllegalStateException::class.java) { runBlocking { store.save(vault.set(a, "a1")) } }
        store.save(store.open().vault.set(a, "a1")).saved()
    }

    @Test fun closeWaitsForRunningSave() = test {
        val vault = store.open().vault
        val writing = CompletableDeferred<Unit>()
        val goOn = CompletableDeferred<Unit>()
        file.beforeWrite = { writing.complete(Unit); goOn.await() }
        kotlinx.coroutines.coroutineScope {
            val save = async(Dispatchers.Default) { store.save(vault.set(a, "a1")) }
            writing.await()
            val close = launch(Dispatchers.Default) { store.close() }
            kotlinx.coroutines.delay(100)
            assertFalse(close.isCompleted)
            goOn.complete(Unit)
            save.await().saved()
        }
        assertEquals("a1", decode(file.content).entry(a)!!.secret)
    }
}
