package eu.clearpass.app.settings

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DataStoreSettingsTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "settings.preferences_pb") }

    /** Opens the file, runs [block] and closes it again. */
    private fun <T> opened(block: suspend (SettingsStore) -> T): T = runBlocking {
        val job = Job()
        try {
            block(DataStoreSettings(file, CoroutineScope(Dispatchers.IO + job)))
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun startsWithDefaults() = assertEquals(AppSettings(), opened { it.data.first() })

    @Test fun settingsSurviveReopening() {
        val all = AppSettings(
            location = VaultLocation("content://x/1", "Mein Tresor.kdbx", "abc"), lockAfterLeavingSeconds = 0, lockOnScreenOff = false,
            lockAfterIdleSeconds = 900, clearClipboardSeconds = 120, sealedPassword = SealedPassword(byteArrayOf(1, -2), byteArrayOf(3, 0, -4)),
            lastPasswordUnlock = Instant.ofEpochMilli(1_800_000_000_123), lastPasswordBoot = 12, fasterUnlockDeclined = true, backupFolder = "content://y",
            googleBackup = true,
            neverFill = setOf("web:bank.example", "app:com.bank"),
        )
        opened { it.update { all } }
        assertEquals(all, opened { it.data.first() })
        // Values can be taken back, too.
        opened { it.update { AppSettings() } }
        assertEquals(AppSettings(), opened { it.data.first() })
    }

    @Test fun brokenSettingsFileFallsBackToDefaults() {
        file.writeBytes(ByteArray(200) { (it * 37).toByte() })
        assertEquals(AppSettings(), opened { it.data.first() })
        opened { it.update { s -> s.copy(clearClipboardSeconds = 15) } }
        assertEquals(15, opened { it.data.first() }.clearClipboardSeconds)
    }
}
