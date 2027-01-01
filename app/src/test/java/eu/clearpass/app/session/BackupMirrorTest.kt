package eu.clearpass.app.session

import eu.clearpass.app.FakeSettings
import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.TestVaults
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.VaultStorage
import eu.clearpass.app.store.VaultStore
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import java.io.File
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class BackupMirrorTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun copiesAfterEachSaveAndLostFolderDoesNotBlockSaving() = runTest {
        val file = FakeVaultFile(VaultCodec.encode(TestVaults.empty()))
        val settings = FakeSettings()
        val io = StandardTestDispatcher(testScheduler)
        val places = object : VaultPlaces {
            override fun store(location: VaultLocation) = VaultStore(file, VaultStorage(File(folder.root, location.dir)), Clock.systemUTC(), io)
            override fun file(location: VaultLocation) = file
            override fun deleteCopies(location: VaultLocation) = Unit
            override suspend fun endBackups() = Unit
            override fun release(uri: String) = Unit
        }
        val session = VaultSession(backgroundScope, settings, Clock.systemUTC(), 1, places)
        val copied = mutableListOf<String>()
        var broken = false
        val mirror = BackupMirror(backgroundScope, session, settings) { to, _ -> if (broken) throw IOException() else copied += to }
        runCurrent()
        val location = VaultLocation("content://1", "x", "eins")
        session.connect(location, TestVaults.PASSWORD)
        fun save() {
            session.edit { now -> addEntry(root.uuid, EntryDraft("A", "", "", "", ""), now).first }
            runCurrent()
        }
        save()
        assertEquals(emptyList<String>(), copied)

        settings.update { it.copy(backupFolder = "content://ordner") }
        runCurrent()
        assertEquals(1, copied.size)
        save()
        assertEquals(2, copied.size)
        assertFalse(mirror.failed.value)

        broken = true
        save()
        assertTrue(mirror.failed.value)
        assertEquals(SyncState.InFile, (session.state.value as SessionState.Open).sync)
        broken = false
        save()
        assertFalse(mirror.failed.value)
    }
}
