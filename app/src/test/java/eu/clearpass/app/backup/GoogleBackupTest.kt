package eu.clearpass.app.backup

import eu.clearpass.app.FakeSettings
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.VaultStorage
import java.io.File
import java.time.Clock
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GoogleBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val settings = FakeSettings()
    private val copies by lazy { VaultStorage(File(folder.root, "eins")).also { it.base = byteArrayOf(1) } }
    private var vault: ByteArray?
        get() = copies.base
        set(value) { copies.base = value }
    private val dir get() = File(folder.root, "google-backup")
    private val backup by lazy { GoogleBackup(dir, settings, Clock.systemUTC()) { copies } }
    private val location = VaultLocation("content://1", "x", "eins")

    @Test fun nothingLiesReadyUntilItIsSwitchedOn() = runTest {
        settings.update { it.copy(location = location) }
        backup.refresh()
        assertFalse(dir.exists())
        settings.update { it.copy(googleBackup = true) }
        backup.refresh()
        assertArrayEquals(byteArrayOf(1), backup.read()!!.bytes)
        assertEquals(1, dir.list()!!.size)
    }

    @Test fun theCopyFollowsTheVault() = runTest {
        settings.update { it.copy(location = location, googleBackup = true) }
        backup.refresh()
        vault = byteArrayOf(2)
        backup.refresh()
        assertArrayEquals(byteArrayOf(2), backup.read()!!.bytes)
    }

    @Test fun switchingOffDeletesTheCopy() = runTest {
        settings.update { it.copy(location = location, googleBackup = true) }
        backup.refresh()
        settings.update { it.copy(googleBackup = false) }
        backup.refresh()
        assertNull(backup.read())
    }

    /** Perhaps the user made a new vault without knowing about it. */
    @Test fun whatAndroidRestoredWaitsForAVaultAndThenStaysOnTheDevice() = runTest {
        dir.mkdirs()
        File(dir, "base.kdbx").writeBytes(byteArrayOf(9))
        backup.refresh()
        assertArrayEquals(byteArrayOf(9), backup.read()!!.bytes)
        settings.update { it.copy(location = location) }
        backup.refresh()
        assertNull(backup.read())
        assertArrayEquals(byteArrayOf(9), copies.backups().single().file.readBytes())
    }

    @Test fun aCopyOfTheVaultItselfIsNotKeptTwice() = runTest {
        dir.mkdirs()
        File(dir, "base.kdbx").writeBytes(byteArrayOf(1))
        settings.update { it.copy(location = location) }
        backup.refresh()
        assertNull(backup.read())
        assertEquals(0, copies.backups().size)
    }

    @Test fun anUnreadVaultNeverReplacesTheCopy() = runTest {
        settings.update { it.copy(location = location, googleBackup = true) }
        backup.refresh()
        vault = null
        backup.refresh()
        assertArrayEquals(byteArrayOf(1), backup.read()!!.bytes)
    }
}
