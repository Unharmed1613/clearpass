package eu.clearpass.app.backup

import eu.clearpass.app.FakeSettings
import eu.clearpass.app.settings.VaultLocation
import java.io.File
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
    private var vault: ByteArray? = byteArrayOf(1)
    private val dir get() = File(folder.root, "google-backup")
    private val backup by lazy { GoogleBackup(dir, settings) { vault } }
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

    @Test fun whatAndroidRestoredWaitsUntilThereIsAVault() = runTest {
        dir.mkdirs()
        File(dir, "base.kdbx").writeBytes(byteArrayOf(9))
        backup.refresh()
        assertArrayEquals(byteArrayOf(9), backup.read()!!.bytes)
        settings.update { it.copy(location = location) }
        backup.refresh()
        assertNull(backup.read())
    }

    @Test fun anUnreadVaultNeverReplacesTheCopy() = runTest {
        settings.update { it.copy(location = location, googleBackup = true) }
        backup.refresh()
        vault = null
        backup.refresh()
        assertArrayEquals(byteArrayOf(1), backup.read()!!.bytes)
    }
}
