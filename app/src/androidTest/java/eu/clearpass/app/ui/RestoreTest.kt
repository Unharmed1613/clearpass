package eu.clearpass.app.ui

import android.net.Uri
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.backup.VaultCopy
import eu.clearpass.app.entryTitled
import eu.clearpass.app.secret
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreTest : UiTest() {
    private val backup = VaultCodec.encode(TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("Bank", "me", "geheim", "", ""), Instant.EPOCH) }.first)
    private val target = Uri.parse("content://test/neu")
    private val place = FakeVaultFile().also { files[target.toString()] = it }

    private fun chooseBackup(bytes: ByteArray? = backup) {
        pick = Uri.parse("content://test/backup")
        if (bytes == null) exports.clear() else exports["content://test/backup"] = bytes
        tap(R.string.restore_choose)
    }

    private fun enter(password: String) {
        type(R.string.master_password, password)
        tap(R.string.restore_next)
    }

    /** Newest first. How a time looks depends on the device. */
    private fun tapState(index: Int) {
        val states = hasText("2026", substring = true) and hasClickAction()
        await { compose.onAllNodes(states).fetchSemanticsNodes().size == 2 }
        compose.onAllNodes(states)[index].performClick()
    }

    @Test fun aBackupBecomesANewVaultFile() {
        show()
        tap(R.string.setup_restore)
        chooseBackup("kein Tresor, aber lang genug, um einer zu sein".toByteArray())
        awaitText(R.string.error_not_a_vault)
        chooseBackup(null)
        awaitText(R.string.import_unreadable)
        chooseBackup()
        awaitText(R.string.restore_password_text)
        enter("falsch")
        awaitText(R.string.error_password)
        enter(TestVaults.PASSWORD)
        awaitText(R.string.restore_place_text)
        pick = target
        tap(R.string.restore_place)
        awaitText("Bank")
        assertEquals("geheim", open.vault.entryTitled("Bank").secret)
        assertArrayEquals(backup, place.content)
    }

    @Test fun whatAndroidBroughtBackIsOffered() {
        googleCopy = VaultCopy(backup, Instant.EPOCH)
        show()
        // Otherwise the user takes the vault for lost and makes a new one.
        val told = hasText(compose.activity.getString(R.string.setup_copy_there, "|").split("|").maxBy { it.length }, substring = true)
        await { compose.onAllNodes(told).fetchSemanticsNodes().isNotEmpty() }
        tap(R.string.setup_restore)
        tap(R.string.google_backup)
        enter(TestVaults.PASSWORD)
        pick = target
        tap(R.string.restore_place)
        awaitText("Bank")
        assertArrayEquals(backup, place.content)
    }

    @Test fun aStateFromTheCloudComesBack() {
        val names = listOf("2026-12-30T10-00-00Z", "2026-12-31T10-00-00Z").map { "clearpass-backup-$it-0a0b0c0d.kdbx" }
        dropbox.files[names[0]] = backup
        dropbox.files[names[1]] = byteArrayOf(1)
        show()
        tap(R.string.setup_restore)
        awaitText(text(R.string.cloud_connect, "Dropbox"))
        signIn()
        tap(text(R.string.restore_from, "Dropbox"))
        tapState(0)
        awaitText(R.string.error_not_a_vault)
        dropbox.offline = true
        tapState(1)
        awaitText(R.string.cloud_not_read)
        dropbox.offline = false
        tapState(1)
        enter(TestVaults.PASSWORD)
        pick = target
        tap(R.string.restore_place)
        awaitText("Bank")
        assertArrayEquals(backup, place.content)
    }

    @Test fun anExistingFileIsLeftAlone() {
        val before = byteArrayOf(1, 2, 3)
        place.content = before
        show()
        tap(R.string.setup_restore)
        chooseBackup()
        awaitText(R.string.restore_password_text)
        enter(TestVaults.PASSWORD)
        awaitText(R.string.restore_place_text)
        pick = target
        tap(R.string.restore_place)
        awaitText(R.string.error_not_empty)
        assertArrayEquals(before, place.content)
        assertEquals(SessionState.NoVault, session.state.value)
        assertTrue(target.toString() in released)
        // Back leads through the steps, not out of the app.
        repeat(3) { goBack() }
        awaitText(R.string.setup_create)
    }
}
