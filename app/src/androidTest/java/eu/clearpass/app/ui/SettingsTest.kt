package eu.clearpass.app.ui

import android.net.Uri
import android.view.WindowManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isOn
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import eu.clearpass.app.MainActivity
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.info.ThisApp
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsTest : UiTest() {
    private fun showSettings(screen: Screen = Screen.Settings) {
        showOpen(TestVaults.empty())
        onMain { services.navigator.open(screen) }
    }

    private fun add() = onMain { session.edit { now -> addEntry(root.uuid, EntryDraft("Neu", "", "", "", ""), now).first } }

    private fun minutes(n: Int) = compose.activity.resources.getQuantityString(R.plurals.minutes, n, n)

    @Test fun changedLockTimeIsStored() {
        showSettings()
        tap(R.string.set_leaving)
        tap(minutes(15))
        await { settings.now.lockAfterLeavingSeconds == 900 }
        tap(R.string.set_screen_off)
        await { !settings.now.lockOnScreenOff }
    }

    @Test fun fingerprintNeedsMasterPassword() {
        fingerprint.available = true
        showSettings()
        tap(R.string.set_fingerprint)
        type(R.string.master_password, "falsch")
        tap(R.string.ok)
        awaitText(R.string.password_wrong)
        assertNull(settings.now.sealedPassword)
        type(R.string.master_password, TestVaults.PASSWORD)
        tap(R.string.ok)
        await { settings.now.sealedPassword != null }
        tap(R.string.set_fingerprint)
        await { settings.now.sealedPassword == null }
    }

    private fun changePassword(current: String) {
        showSettings(Screen.ChangePassword)
        type(R.string.change_current, current)
        type(R.string.change_new, "ein neues Passwort")
        type(R.string.password_repeat, "ein neues Passwort")
        scrollAndTap(R.string.change_button)
    }

    @Test fun passwordChangeNeedsCurrentPassword() {
        changePassword("falsch")
        awaitText(R.string.password_wrong)
        assertEquals(0, file.writes)
    }

    @Test fun passwordIsChanged() {
        changePassword(TestVaults.PASSWORD)
        awaitText(R.string.change_done)
        assertNotNull(inFile("ein neues Passwort"))
    }

    @Test fun passwordChangeOfflineSaysSo() {
        showSettings(Screen.ChangePassword)
        file.offline = true
        type(R.string.change_current, TestVaults.PASSWORD)
        type(R.string.change_new, "ein neues Passwort")
        type(R.string.password_repeat, "ein neues Passwort")
        scrollAndTap(R.string.change_button)
        awaitText(R.string.change_unreachable)
    }

    @Test fun disconnectWarnsAboutWaitingChanges() {
        showSettings()
        file.offline = true
        add()
        awaitText(R.string.sync_waiting)
        val before = file.content
        scrollAndTap(R.string.set_other_vault)
        awaitText(R.string.set_other_vault_waiting)
        val button = compose.onNode(hasText(text(R.string.set_disconnect)) and hasClickAction())
        button.assertIsNotEnabled()
        tap(R.string.set_other_vault_accept)
        button.performClick()
        await { session.state.value == SessionState.NoVault }
        awaitText(R.string.setup_open)
        assertArrayEquals(before, file.content)
    }

    /** The file may be gone for good. */
    @Test fun disconnectWarnsWhenOnlyTheDeviceHasTheVault() {
        showSettings()
        onMain { session.lock() }
        file.offline = true
        onMain { session.unlock(TestVaults.PASSWORD) }
        await { (session.state.value as? SessionState.Open)?.sync is SyncState.FromDevice }
        onMain { services.navigator.open(Screen.Settings) }
        scrollAndTap(R.string.set_other_vault)
        awaitText(R.string.set_other_vault_device)
        compose.onNode(hasText(text(R.string.set_disconnect)) and hasClickAction()).assertIsNotEnabled()
        tap(R.string.set_other_vault_device_accept)
        tap(R.string.set_disconnect)
        await { session.state.value == SessionState.NoVault }
    }

    @Test fun exportHoldsTheLastChange() {
        showSettings(Screen.Backups)
        add()
        val before = open.vault.allEntries().size
        pick = Uri.parse("content://test/export")
        tap(R.string.backup_export)
        awaitText(R.string.backups_saved)
        val exported = VaultCodec.decode(exports.getValue("content://test/export"), VaultCodec.credentials(TestVaults.PASSWORD))
        assertEquals(before, exported.allEntries().size)
    }

    @Test fun googleBackupIsOffUntilTheUserAgrees() {
        showSettings(Screen.Backups)
        assertFalse(settings.now.googleBackup)
        tap(R.string.google_backup)
        awaitText(R.string.google_backup_ask)
        tap(R.string.cancel)
        assertFalse(settings.now.googleBackup)
        tap(R.string.google_backup)
        tap(R.string.switch_on)
        await { compose.onAllNodes(isOn()).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(settings.now.googleBackup)
        tap(R.string.google_backup)
        await { !settings.now.googleBackup }
    }

    @Test fun lostFolderDoesNotBlockSaving() {
        brokenBackupFolder = true
        showSettings(Screen.Backups)
        awaitText(R.string.backups_none)
        pick = Uri.parse("content://test/tree")
        tap(R.string.backups_folder_choose)
        awaitText(R.string.backups_folder_failed)
        add()
        awaitSync(SyncState.InFile)
        await { !isShown(R.string.backups_none) }
        scrollAndTap(R.string.backups_save_as)
        awaitText(R.string.backups_saved)
        // Where the user is looking, although the page is longer than the screen.
        node(R.string.backups_saved).assertIsDisplayed()
    }

    @Test fun infoPageIsInTheMenuAndNotInTheSettings() {
        showOpen(TestVaults.empty())
        tapIcon(R.string.menu)
        tap(R.string.info_page_title)
        awaitText(R.string.info_page_privacy)
        assertTrue(isShown("clearpass"))
        goBack()
        await { !isShown(R.string.info_page_privacy) }
        onMain { services.navigator.open(Screen.Settings) }
        awaitText(R.string.set_locking)
        assertFalse(isShown(R.string.info_page_libraries))
    }

    @Test fun infoPageNamesEveryThirdPartyWithItsLicense() {
        showSettings(Screen.Info)
        scrollAndTap(R.string.info_page_libraries)
        for (name in listOf("kotpass", "Bouncy Castle", "Okio", "EFF", "dys2p", "AndroidX", "kotlinx.coroutines", "Protocol Buffers")) await { isShown(name) }
        val (licenses, withoutText) = ThisApp.libraries.map { it.license }.distinct().partition { it.text != null }
        // Google does not ship its license as a text for apps.
        assertEquals(listOf("Android Software Development Kit License"), withoutText.map { it.name })
        for (license in licenses) {
            val text = compose.activity.resources.openRawResource(license.text!!).bufferedReader().use { it.readText() }
            assertTrue(license.name, text.length > 500)
        }
        compose.onNode(hasText("MIT License (kotpass)") and hasClickAction()).performScrollTo().performClick()
        await { isShown("Denis T.") }
    }
}

class WindowTest {
    @Test fun windowIsSecure() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { assertTrue(it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
        }
    }
}
