package eu.clearpass.app.session

import eu.clearpass.app.FakeSettings
import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.secret
import eu.clearpass.app.settings.SealedPassword
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.FileMatch
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.store.SaveResult
import eu.clearpass.app.store.VaultStorage
import eu.clearpass.app.store.VaultStore
import eu.clearpass.app.title
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.OpenError
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.editEntry
import eu.clearpass.app.vault.toDraft
import eu.clearpass.app.vault.withMasterPassword
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class VaultSessionTest {
    @get:Rule val folder = TemporaryFolder()

    private val t0 = Instant.parse("2027-01-02T09:00:00Z")
    private val clock = object : Clock() {
        var now: Instant = t0.plusSeconds(60)
        override fun instant() = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?) = this
    }

    private val a: UUID
    private val file: FakeVaultFile

    init {
        val empty = TestVaults.empty()
        val (vault, id) = empty.addEntry(empty.root.uuid, EntryDraft("A", "", "a0", "", ""), t0)
        a = id
        file = FakeVaultFile(VaultCodec.encode(vault))
    }

    private val location = VaultLocation("content://1", "Test.kdbx", "eins")
    private val files = mutableMapOf(location.uri to file)
    private val released = mutableListOf<String>()
    private var ended = 0
    private val settings = FakeSettings()

    private fun dir(location: VaultLocation) = File(folder.root, location.dir)

    private fun TestScope.session(): VaultSession {
        val io = StandardTestDispatcher(testScheduler)
        val places = object : VaultPlaces {
            override fun store(location: VaultLocation) = VaultStore(file(location), VaultStorage(dir(location)), clock, io)
            override fun file(location: VaultLocation) = files.getValue(location.uri)
            override fun deleteCopies(location: VaultLocation) { dir(location).deleteRecursively() }
            override suspend fun endBackups() { ended++ }
            override fun release(uri: String) { released += uri }
        }
        return VaultSession(backgroundScope, settings, clock, bootCount = 3, places).also { runCurrent() }
    }

    private suspend fun TestScope.opened(): VaultSession = session().also {
        assertEquals(UnlockResult.Ok, it.connect(location, TestVaults.PASSWORD))
        runCurrent()
    }

    private val VaultSession.open get() = state.value as SessionState.Open
    private fun VaultSession.secret(id: UUID = a) = open.vault.entry(id)?.secret

    private fun VaultSession.set(password: String, id: UUID = a) = edit { now -> editEntry(id, entry(id)!!.toDraft().copy(password = password), now) }

    private fun inFile(password: String = TestVaults.PASSWORD): Vault = VaultCodec.decode(file.content, VaultCodec.credentials(password))

    private fun onComputer(edit: Vault.() -> Vault) {
        file.content = VaultCodec.encode(inFile().edit())
    }

    private fun VaultSession.typeDraft(change: EntryDraft.() -> EntryDraft) = changeDraft(editor.value!!.draft.change())

    // Opening and locking

    @Test fun startsWithoutVault() = runTest { assertEquals(SessionState.NoVault, session().state.value) }

    @Test fun connectUnlockLock() = runTest {
        val session = opened()
        assertEquals("a0", session.secret())
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals(location, settings.now.location)
        session.lock()
        assertEquals(SessionState.Locked("Test.kdbx"), session.state.value)
        assertEquals(UnlockResult.Failed(OpenError.WrongPasswordOrDamaged), session.unlock("falsch"))
        assertTrue(session.state.value is SessionState.Locked)
        assertEquals(UnlockResult.Ok, session.unlock(TestVaults.PASSWORD))
        assertEquals("a0", session.secret())
        // A new process starts locked.
        assertEquals(SessionState.Locked("Test.kdbx"), session().state.value)
    }

    @Test fun createdVaultIsOpenAndInFile() = runTest {
        file.content = ByteArray(0)
        val session = session()
        assertEquals(UnlockResult.Ok, session.create(location, "neu", rounds = 3))
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals(session.open.vault.root.uuid, inFile("neu").root.uuid)
        assertEquals(location, settings.now.location)
    }

    @Test fun createLeavesFileWithContentAlone() = runTest {
        val before = file.content
        val session = session()
        assertEquals(UnlockResult.FileNotEmpty, session.create(location, "neu", rounds = 3))
        assertEquals(SessionState.NoVault, session.state.value)
        assertArrayEquals(before, file.content)
        assertNull(settings.now.location)
    }

    @Test fun restoredVaultIsOpenAndInFile() = runTest {
        val backup = file.content
        file.content = ByteArray(0)
        val session = session()
        assertEquals(UnlockResult.Failed(OpenError.WrongPasswordOrDamaged), session.restore(location, backup, "falsch"))
        assertEquals(SessionState.NoVault, session.state.value)
        assertEquals(UnlockResult.Ok, session.restore(location, backup, TestVaults.PASSWORD))
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a0", session.secret())
        assertArrayEquals(backup, file.content)
        assertEquals(location, settings.now.location)
    }

    @Test fun failedConnectKeepsNothing() = runTest {
        val session = session()
        assertEquals(UnlockResult.Failed(OpenError.WrongPasswordOrDamaged), session.connect(location, "falsch"))
        file.offline = true
        file.accessLost = true
        assertEquals(UnlockResult.Unreachable(accessLost = true), session.connect(location, TestVaults.PASSWORD))
        assertNull(settings.now.location)
        assertFalse(dir(location).exists())
        assertEquals(SessionState.NoVault, session.state.value)
    }

    @Test fun offlineUnlockShowsStateFromDevice() = runTest {
        opened()
        file.offline = true
        file.accessLost = true
        val session = session()
        session.unlock(TestVaults.PASSWORD)
        assertEquals(SyncState.FromDevice(accessLost = true, fileUnreadable = false), session.open.sync)
        // Trying again does not claim that changes are waiting.
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.FromDevice(accessLost = true, fileUnreadable = false), session.open.sync)
        file.offline = false
        file.accessLost = false
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
    }

    @Test fun fingerprintUnlockDoesNotExtendTwoWeeks() = runTest {
        val session = opened()
        assertEquals(clock.now, settings.now.lastPasswordUnlock)
        assertEquals(3, settings.now.lastPasswordBoot)
        val first = clock.now
        clock.now = first.plusSeconds(1000)
        session.lock()
        session.unlock(TestVaults.PASSWORD, byFingerprint = true)
        assertEquals(first, settings.now.lastPasswordUnlock)
        session.lock()
        session.unlock(TestVaults.PASSWORD)
        assertEquals(clock.now, settings.now.lastPasswordUnlock)
    }

    /** The screen goes off while the key is still being calculated. */
    @Test fun lockWhileUnlockingIsNotForgotten() = runTest {
        val session = opened()
        session.lock()
        val unlocking = async { session.unlock(TestVaults.PASSWORD) }
        file.beforeRead = { session.lock() }
        unlocking.await()
        assertTrue(session.state.value is SessionState.Locked)
        file.beforeRead = {}
        session.unlock(TestVaults.PASSWORD)
        assertEquals("a0", session.secret())
    }

    // Saving

    @Test fun editIsVisibleBeforeSaved() = runTest {
        val session = opened()
        session.set("a1")
        assertEquals("a1", session.secret())
        assertEquals(SyncState.Saving, session.open.sync)
        assertEquals("a0", inFile().entry(a)!!.secret)
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a1", inFile().entry(a)!!.secret)
    }

    @Test fun editDuringSaveKeepsBoth() = runTest {
        val session = opened()
        val goOn = CompletableDeferred<Unit>()
        file.beforeWrite = { goOn.await() }
        session.set("a1")
        runCurrent()
        session.edit { now -> addEntry(root.uuid, EntryDraft("B", "", "b0", "", ""), now).first }
        file.beforeWrite = {}
        goOn.complete(Unit)
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals(mapOf("A" to "a1", "B" to "b0"), inFile().allEntries().associate { it.title to it.secret })
        assertEquals(mapOf("A" to "a1", "B" to "b0"), session.open.vault.allEntries().associate { it.title to it.secret })
        assertEquals(emptyList<Any>(), session.open.notices)
    }

    @Test fun offlineEditWaitsAndRetryDelivers() = runTest {
        val session = opened()
        file.offline = true
        session.set("a1")
        runCurrent()
        assertEquals(SyncState.Waiting(KeepReason.UNREACHABLE, accessLost = false), session.open.sync)
        file.offline = false
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a1", inFile().entry(a)!!.secret)
    }

    @Test fun deviceThatCannotStoreIsReported() = runTest {
        val session = opened()
        dir(location).deleteRecursively()
        dir(location).writeText("in the way")
        session.set("a1")
        runCurrent()
        assertEquals(SyncState.NotStored, session.open.sync)
        assertEquals("a1", session.secret())
        dir(location).delete()
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a1", inFile().entry(a)!!.secret)
    }

    @Test fun unknownDataAsksBeforeFirstEdit() = runTest {
        file.content = TestVaults.bytes("unknown-xml")
        val before = file.content
        val session = opened()
        val id = session.open.vault.allEntries().first().uuid
        val old = session.secret(id)
        assertFalse(session.set("neu", id))
        assertFalse(session.startEditor(id, session.open.vault.root.uuid))
        assertNull(session.editor.value)
        runCurrent()
        assertEquals(old, session.secret(id))
        assertEquals(SyncState.Waiting(KeepReason.UNKNOWN_DATA, accessLost = false), session.open.sync)
        session.keepUnknownData()
        assertEquals(SyncState.InFile, session.open.sync)
        session.set("neu", id)
        session.acceptUnknownLoss()
        runCurrent()
        assertArrayEquals(before, file.content)
        assertTrue(session.set("neu", id))
        runCurrent()
        assertEquals("neu", inFile().entry(id)!!.secret)
        assertEquals(SyncState.InFile, session.open.sync)
    }

    // The editor

    @Test fun editorSavesChangesAndNewEntries() = runTest {
        val session = opened()
        val root = session.open.vault.root.uuid
        assertTrue(session.startEditor(a, root))
        session.typeDraft { copy(password = "a1") }
        session.saveEditor()
        assertNull(session.editor.value)
        session.startEditor(null, root)
        session.typeDraft { copy(title = "B") }
        session.saveEditor()
        runCurrent()
        assertEquals("a1", inFile().entry(a)!!.secret)
        assertEquals(setOf("A", "B"), inFile().allEntries().map { it.title }.toSet())
    }

    /** A merge while typing changed another field of the same entry. */
    @Test fun editorOnlyWritesWhatTheUserChanged() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "a1") }
        onComputer { editEntry(a, entry(a)!!.toDraft().copy(userName = "vom PC"), t0.plusSeconds(30)) }
        session.edit { now -> addEntry(root.uuid, EntryDraft("B", "", "", "", ""), now).first }
        runCurrent()
        session.saveEditor()
        runCurrent()
        assertEquals("a1" to "vom PC", inFile().entry(a)!!.toDraft().let { it.password to it.userName })
    }

    @Test fun editorBringsBackEntryThatVanishedMeanwhile() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "a1") }
        onComputer { deleteEntryForever(a, t0.plusSeconds(30)) }
        session.edit { now -> addEntry(root.uuid, EntryDraft("B", "", "", "", ""), now).first }
        runCurrent()
        assertNull(session.open.vault.entry(a))
        session.saveEditor()
        runCurrent()
        assertEquals("a1", inFile().allEntries().single { it.title == "A" }.secret)
    }

    @Test fun lockSavesChangedDraft() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "a1") }
        session.lock()
        assertNull(session.editor.value)
        runCurrent()
        assertEquals("a1", inFile().entry(a)!!.secret)
        assertEquals(listOf("a0"), inFile().entry(a)!!.history.map { it.secret })
        session.unlock(TestVaults.PASSWORD)
        assertTrue(session.open.draftWasSaved)
        session.noticesSeen()
        assertFalse(session.open.draftWasSaved)
    }

    @Test fun lockOfflineKeepsDraft() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "a1") }
        file.offline = true
        session.lock()
        session.unlock(TestVaults.PASSWORD)
        assertEquals("a1", session.secret())
    }

    @Test fun lockDropsUntouchedAndEmptyDrafts() = runTest {
        val session = opened()
        val root = session.open.vault.root.uuid
        for (id in listOf(a, null)) {
            session.startEditor(id, root)
            session.lock()
            session.unlock(TestVaults.PASSWORD)
            assertFalse(session.open.draftWasSaved)
        }
        runCurrent()
        assertEquals(0, file.writes)
    }

    @Test fun unlockRightAfterLockWaitsForSave() = runTest {
        val session = opened()
        session.set("a1")
        session.lock()
        assertEquals(UnlockResult.Ok, session.unlock(TestVaults.PASSWORD))
        assertEquals("a1", session.secret())
    }

    /** The other side brought unknown data while an entry was being edited. The draft must not be the price for asking. */
    @Test fun lockKeepsDraftWhileConsentIsMissing() = runTest {
        file.content = VaultCodec.encode(TestVaults.open("unknown-xml"))
        val session = opened()
        val id = session.open.vault.allEntries().first().uuid
        session.startEditor(id, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "neu") }
        file.content = TestVaults.bytes("unknown-xml")
        session.edit { now -> addEntry(root.uuid, EntryDraft("B", "", "", "", ""), now).first }
        runCurrent()
        assertEquals(SyncState.Waiting(KeepReason.UNKNOWN_DATA, accessLost = false), session.open.sync)
        session.lock()
        runCurrent()
        assertArrayEquals(TestVaults.bytes("unknown-xml"), file.content)
        session.unlock(TestVaults.PASSWORD)
        assertEquals("neu", session.secret(id))
        assertNotNull(session.open.vault.allEntries().find { it.title == "B" })
    }

    /** The file became reachable again with unknown data, and only then the vault is locked. */
    @Test fun lockNeverDropsUnknownDataFromAFileReadMeanwhile() = runTest {
        val unknown = TestVaults.bytes("unknown-xml")
        file.content = VaultCodec.encode(TestVaults.open("unknown-xml"))
        val session = opened()
        val id = session.open.vault.allEntries().first().uuid
        session.lock()
        runCurrent()
        file.offline = true
        session.unlock(TestVaults.PASSWORD)
        session.startEditor(id, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "neu") }
        file.offline = false
        file.content = unknown
        // Reads the file, which makes it the state on the device, too.
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        session.lock()
        runCurrent()
        assertArrayEquals(unknown, file.content)
        session.unlock(TestVaults.PASSWORD)
        assertEquals("neu", session.secret(id))
    }

    /** The copy that Android brought back can be the last one there is. */
    @Test fun onlyGivingUpTheVaultEndsTheBackups() = runTest {
        val session = session()
        session.connect(location, "falsch")
        session.create(location, "neu", rounds = 3)
        assertEquals(0, ended)
        session.connect(location, TestVaults.PASSWORD)
        runCurrent()
        assertEquals(0, ended)
        session.disconnect()
        assertEquals(1, ended)
    }

    // Master password and file

    private fun FakeSettings.withFingerprint() { data.value = now.copy(sealedPassword = SealedPassword(byteArrayOf(1), byteArrayOf(2))) }

    @Test fun wrongCurrentPasswordChangesNothing() = runTest {
        val session = opened()
        assertNull(session.changeMasterPassword("falsch", "neu"))
        assertEquals(0, file.writes)
    }

    @Test fun passwordChangeRemovesSealedPassword() = runTest {
        val session = opened()
        settings.withFingerprint()
        assertTrue(session.changeMasterPassword(TestVaults.PASSWORD, "neu") is SaveResult.Saved)
        assertNull(settings.now.sealedPassword)
        session.set("a1")
        runCurrent()
        assertEquals("a1", inFile("neu").entry(a)!!.secret)
        session.lock()
        assertEquals(UnlockResult.Ok, session.unlock("neu"))
    }

    @Test fun passwordChangedOnTheComputer() = runTest {
        val session = opened()
        settings.withFingerprint()
        onComputer { withMasterPassword("neu", t0.plusSeconds(30)) }
        session.set("a1")
        runCurrent()
        assertEquals(SyncState.Waiting(KeepReason.REMOTE_PASSWORD_CHANGED, accessLost = false), session.open.sync)
        assertFalse(session.useFilePassword("falsch"))
        assertNotNull(settings.now.sealedPassword)
        assertTrue(session.useFilePassword("neu"))
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a1", inFile("neu").entry(a)!!.secret)
        assertNull(settings.now.sealedPassword)
    }

    @Test fun unreadableFileCanBeReplaced() = runTest {
        val session = opened()
        file.content = file.content.copyOf(file.content.size / 2)
        session.set("a1")
        runCurrent()
        assertTrue(session.open.sync is SyncState.Waiting)
        session.replaceUnreadableFile()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a1", inFile().entry(a)!!.secret)
    }

    private suspend fun TestScope.withOldPending(): VaultSession {
        val first = opened()
        file.offline = true
        first.set("a1")
        runCurrent()
        file.offline = false
        onComputer { withMasterPassword("neu", t0.plusSeconds(30)) }
        return session().also {
            assertEquals(UnlockResult.Ok, it.unlock("neu"))
            assertTrue(it.open.needsOldPassword)
            assertFalse(it.set("a2"))
            assertFalse(it.startEditor(a, it.open.vault.root.uuid))
        }
    }

    @Test fun oldPendingIsRecovered() = runTest {
        val session = withOldPending()
        assertFalse(session.recoverPending("falsch"))
        assertTrue(session.recoverPending(TestVaults.PASSWORD))
        runCurrent()
        assertFalse(session.open.needsOldPassword)
        assertEquals("a1", inFile("neu").entry(a)!!.secret)
    }

    @Test fun oldPendingIsDiscarded() = runTest {
        val session = withOldPending()
        session.discardPending()
        assertFalse(session.open.needsOldPassword)
        assertTrue(session.set("a2"))
        runCurrent()
        assertEquals("a2", inFile("neu").entry(a)!!.secret)
    }

    @Test fun reselectedFileKeepsFingerprint() = runTest {
        val session = opened()
        settings.withFingerprint()
        val sealed = settings.now.sealedPassword
        file.offline = true
        session.set("a1")
        runCurrent()
        val copy = FakeVaultFile(file.content)
        val place = VaultLocation("content://2", "Neu.kdbx", "zwei")
        files[place.uri] = copy
        assertEquals(FileMatch.SAME, session.moveTo(place))
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("a1", VaultCodec.decode(copy.content, TestVaults.credentials).entry(a)!!.secret)
        assertEquals(sealed, settings.now.sealedPassword)
        // The copies on the device stay where they are.
        assertEquals(VaultLocation("content://2", "Neu.kdbx", "eins"), settings.now.location)
        assertEquals(listOf("content://1"), released)
        assertEquals("Neu.kdbx", session.open.vaultName)
        session.lock()
        assertEquals(SessionState.Locked("Neu.kdbx"), session.state.value)
    }

    @Test fun otherVaultIsNotTakenOver() = runTest {
        val session = opened()
        files["content://2"] = FakeVaultFile(TestVaults.bytes("keepassxc"))
        assertEquals(FileMatch.OTHER_VAULT, session.moveTo(VaultLocation("content://2", "Neu.kdbx", "zwei")))
        assertEquals(location, settings.now.location)
        assertEquals(listOf("content://2"), released)
    }

    /** The screen turns off while a save is running and the user has just confirmed something. */
    @Test fun lockingWhileACallWaitsEndsItWithoutHarm() = runTest {
        val session = opened()
        session.set("a1")
        val call = async { runCatching { session.checkPassword(TestVaults.PASSWORD) } }
        session.lock()
        assertTrue(call.await().exceptionOrNull() is LockedException)
        runCurrent()
        assertEquals("a1", inFile().entry(a)!!.secret)
    }

    @Test fun lockWhileRecoveringStaysLocked() = runTest {
        val session = withOldPending()
        val call = async(start = CoroutineStart.UNDISPATCHED) { runCatching { session.recoverPending(TestVaults.PASSWORD) } }
        session.lock()
        assertTrue(call.await().exceptionOrNull() is LockedException)
        runCurrent()
        assertTrue(session.state.value is SessionState.Locked)
        // The changes are still there and are asked for again.
        assertEquals(UnlockResult.Ok, session.unlock("neu"))
        assertTrue(session.open.needsOldPassword)
        assertTrue(session.recoverPending(TestVaults.PASSWORD))
        runCurrent()
        assertEquals("a1", inFile("neu").entry(a)!!.secret)
    }

    @Test fun lockWhileDiscardingStaysLocked() = runTest {
        val session = withOldPending()
        val call = async(start = CoroutineStart.UNDISPATCHED) { runCatching { session.discardPending() } }
        session.lock()
        call.await()
        runCurrent()
        assertTrue(session.state.value is SessionState.Locked)
        assertEquals(UnlockResult.Ok, session.unlock("neu"))
        assertFalse(session.open.needsOldPassword)
    }

    @Test fun oldPendingComesBeforeEverythingElse() = runTest {
        val session = withOldPending()
        files["content://2"] = FakeVaultFile(file.content)
        val place = VaultLocation("content://2", "Neu.kdbx", "zwei")
        assertTrue(runCatching { session.moveTo(place) }.exceptionOrNull() is OldPasswordFirstException)
        assertTrue(runCatching { session.changeMasterPassword("neu", "neuer") }.exceptionOrNull() is OldPasswordFirstException)
        session.discardPending()
        session.discardPending()
        assertFalse(session.open.needsOldPassword)
    }

    @Test fun retryWithoutChangesLeavesNothingWaiting() = runTest {
        opened()
        file.offline = true
        val session = session()
        session.unlock(TestVaults.PASSWORD)
        session.retrySave()
        runCurrent()
        session.lock()
        runCurrent()
        // Now the master password is changed on the computer. Nothing of ours is waiting, so nothing is asked.
        file.offline = false
        onComputer { withMasterPassword("neu", clock.now) }
        assertEquals(UnlockResult.Ok, session.unlock("neu"))
        assertFalse(session.open.needsOldPassword)
    }

    @Test fun retryWithoutChangesTakesOverTheFile() = runTest {
        opened()
        file.offline = true
        val session = session()
        session.unlock(TestVaults.PASSWORD)
        file.offline = false
        onComputer { editEntry(a, entry(a)!!.toDraft().copy(password = "pc"), t0.plusSeconds(90)) }
        val writes = file.writes
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertEquals("pc", session.secret())
        assertEquals(writes, file.writes)
    }

    @Test fun retryDoesNotAskAboutUnknownData() = runTest {
        file.content = TestVaults.bytes("unknown-xml")
        opened()
        file.offline = true
        val session = session()
        session.unlock(TestVaults.PASSWORD)
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.FromDevice(accessLost = false, fileUnreadable = false), session.open.sync)
        file.offline = false
        session.retrySave()
        runCurrent()
        assertEquals(SyncState.InFile, session.open.sync)
        assertTrue(session.open.vault.unknownElements.isNotEmpty())
    }

    // Leaving the app with an open editor

    @Test fun draftIsKeptWhenTheAppIsKilled() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "erzeugt") }
        session.keepDraft()
        runCurrent()
        assertEquals("erzeugt", session.editor.value?.draft?.password)
        // A new process.
        val next = session()
        next.unlock(TestVaults.PASSWORD)
        assertEquals("erzeugt", next.secret())
    }

    @Test fun keptDraftCanStillBeDiscarded() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "erzeugt") }
        session.keepDraft()
        session.keepDraft()
        session.dropEditor()
        runCurrent()
        assertEquals("a0", inFile().entry(a)!!.secret)
        assertEquals(listOf("a0", "erzeugt"), inFile().entry(a)!!.history.map { it.secret })
    }

    @Test fun keptNewEntryIsNotDoubledAndCanBeDiscarded() = runTest {
        val session = opened()
        session.startEditor(null, session.open.vault.root.uuid)
        session.typeDraft { copy(title = "Neu") }
        session.keepDraft()
        session.typeDraft { copy(password = "p") }
        session.keepDraft()
        session.saveEditor()
        runCurrent()
        assertEquals(listOf("p"), inFile().allEntries().filter { it.title == "Neu" }.map { it.secret })
        session.startEditor(null, session.open.vault.root.uuid)
        session.typeDraft { copy(title = "Doch nicht") }
        session.keepDraft()
        session.dropEditor()
        runCurrent()
        assertTrue(inFile().allEntries().none { it.title == "Doch nicht" })
    }

    @Test fun lockingAfterKeepingSaysThatItSaved() = runTest {
        val session = opened()
        session.startEditor(a, session.open.vault.root.uuid)
        session.typeDraft { copy(password = "erzeugt") }
        session.keepDraft()
        runCurrent()
        session.lock()
        session.unlock(TestVaults.PASSWORD)
        assertTrue(session.open.draftWasSaved)
        assertEquals("erzeugt", session.secret())
    }

    // Full device

    @Test fun unlocksEvenIfSettingsCannotBeStored() = runTest {
        opened()
        val session = session()
        settings.full = true
        assertEquals(UnlockResult.Ok, session.unlock(TestVaults.PASSWORD))
        assertEquals("a0", session.secret())
    }

    @Test fun connectNeedsToRememberTheFile() = runTest {
        val session = session()
        settings.full = true
        assertEquals(UnlockResult.NotStored, session.connect(location, TestVaults.PASSWORD))
        assertEquals(SessionState.NoVault, session.state.value)
        settings.full = false
        assertEquals(UnlockResult.Ok, session.connect(location, TestVaults.PASSWORD))
    }

    @Test fun connectingTwiceIsHarmless() = runTest {
        val session = opened()
        assertEquals(UnlockResult.Ok, session.connect(location, TestVaults.PASSWORD))
        assertEquals("a0", session.secret())
    }

    @Test fun lockWhileDisconnectingIsHarmless() = runTest {
        val session = opened()
        session.set("a1")
        val call = async(start = CoroutineStart.UNDISPATCHED) { session.disconnect() }
        session.lock()
        call.await()
        runCurrent()
        assertEquals(SessionState.NoVault, session.state.value)
        assertEquals("a1", inFile().entry(a)!!.secret)
    }

    @Test fun disconnectSavesAnEditMadeDuringASave() = runTest {
        val session = opened()
        val go = CompletableDeferred<Unit>()
        file.beforeWrite = { go.await() }
        session.set("a1")
        runCurrent()
        session.set("a2")
        val call = async(start = CoroutineStart.UNDISPATCHED) { session.disconnect() }
        go.complete(Unit)
        call.await()
        assertEquals("a2", inFile().entry(a)!!.secret)
    }

    @Test fun disconnectLeavesFileAlone() = runTest {
        val session = opened()
        settings.withFingerprint()
        val before = file.content
        session.disconnect()
        assertEquals(SessionState.NoVault, session.state.value)
        assertArrayEquals(before, file.content)
        assertFalse(dir(location).exists())
        assertNull(settings.now.location)
        assertNull(settings.now.sealedPassword)
        assertEquals(listOf("content://1"), released)
        // And the way is free for another one.
        assertEquals(UnlockResult.Ok, session.connect(location.copy(dir = "drei"), TestVaults.PASSWORD))
    }
}
