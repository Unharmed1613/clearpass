package eu.clearpass.app.ui

import android.net.Uri
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.security.FingerprintResult
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.settings.SealedPassword
import eu.clearpass.app.vault.VaultCodec
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupTest : UiTest() {
    private val uri = Uri.parse("content://test/neu")
    private val picked = FakeVaultFile().also { files[uri.toString()] = it }

    private fun field(label: Int) = compose.onNode(hasText(text(label)) and hasSetTextAction())

    private fun startCreating() {
        show()
        pick = uri
        tap(R.string.setup_create)
        awaitText(R.string.create_warning)
    }

    @Test fun createNeedsMatchingPasswordsAndConsent() {
        startCreating()
        val button = compose.onNode(hasText(text(R.string.create_button)) and androidx.compose.ui.test.hasClickAction())
        button.assertIsNotEnabled()
        node(R.string.create_understood).performScrollTo().performClick()
        button.assertIsNotEnabled()
        field(R.string.master_password).performTextInput("ein langes Passwort")
        button.assertIsNotEnabled()
        field(R.string.password_repeat).performTextInput("ein anderes")
        button.assertIsNotEnabled()
        field(R.string.password_repeat).performTextClearance()
        field(R.string.password_repeat).performTextInput("ein langes Passwort")
        button.assertIsEnabled()
        node(R.string.create_understood).performClick()
        button.assertIsNotEnabled()
        node(R.string.create_understood).performClick()
        button.performScrollTo().performClick()
        await { session.state.value is SessionState.Open }
        assertEquals(open.vault.root.uuid, VaultCodec.decode(picked.content, VaultCodec.credentials("ein langes Passwort")).root.uuid)
    }

    @Test fun shortPasswordWarnsButWorks() {
        startCreating()
        field(R.string.master_password).performTextInput("12345678901")
        awaitText(R.string.password_short)
        field(R.string.master_password).performTextInput("2")
        compose.waitForIdle()
        assertFalse(isShown(R.string.password_short))
    }

    @Test fun cancelledFilePickerChangesNothing() {
        show()
        tap(R.string.setup_open)
        await { picks == 1 }
        compose.waitForIdle()
        node(R.string.setup_open).assertExists()
        assertNull(settings.now.location)
    }

    @Test fun readOnlyFileIsRefused() {
        show()
        pick = Uri.parse("content://test/nurlesen")
        tap(R.string.setup_open)
        awaitText(R.string.file_read_only)
    }

    @Test fun opensExistingVaultAndSetsUpFingerprint() {
        picked.content = TestVaults.bytes("keepassxc")
        fingerprint.available = true
        show()
        pick = uri
        tap(R.string.setup_open)
        type(R.string.master_password, TestVaults.PASSWORD)
        tap(R.string.unlock_next_fingerprint)
        tap(R.string.unlock)
        await { settings.now.sealedPassword != null }
        assertEquals(TestVaults.PASSWORD, fingerprint.sealed)
        assertEquals(uri.toString(), settings.now.location?.uri)
        assertEquals(0, picked.writes)
    }

    @Test fun backWaitsUntilTheVaultIsCreated() {
        startCreating()
        val go = kotlinx.coroutines.CompletableDeferred<Unit>()
        picked.beforeWrite = { go.await() }
        field(R.string.master_password).performTextInput("ein langes Passwort")
        field(R.string.password_repeat).performTextInput("ein langes Passwort")
        scrollAndTap(R.string.create_understood)
        compose.onNode(hasText(text(R.string.create_button)) and androidx.compose.ui.test.hasClickAction()).performScrollTo().performClick()
        goBack()
        awaitText(R.string.create_title)
        assertEquals(emptyList<String>(), released)
        go.complete(Unit)
        await { session.state.value is SessionState.Open }
    }

    @Test fun createLeavesFileWithContentAlone() {
        picked.content = byteArrayOf(1, 2, 3)
        startCreating()
        field(R.string.master_password).performTextInput("ein langes Passwort")
        field(R.string.password_repeat).performTextInput("ein langes Passwort")
        scrollAndTap(R.string.create_understood)
        compose.onNode(hasText(text(R.string.create_button)) and androidx.compose.ui.test.hasClickAction()).performScrollTo().performClick()
        awaitText(R.string.error_not_empty)
        assertArrayEquals(byteArrayOf(1, 2, 3), picked.content)
    }
}

class UnlockTest : UiTest() {
    private fun showLocked() {
        file.content = VaultCodec.encode(TestVaults.empty())
        onMain {
            session.connect(location, TestVaults.PASSWORD)
            session.lock()
        }
        show()
    }

    private fun enableFingerprint(unlockedAt: Instant = Instant.now(), boot: Int = 1) {
        fingerprint.available = true
        settings.data.value = settings.now.copy(sealedPassword = SealedPassword(byteArrayOf(1), byteArrayOf(2)), lastPasswordUnlock = unlockedAt, lastPasswordBoot = boot)
    }

    private val field get() = compose.onNode(hasText(text(R.string.master_password)) and hasSetTextAction())

    @Test fun wrongPasswordShowsReasonAndKeepsScreen() {
        showLocked()
        type(R.string.master_password, "falsch")
        tap(R.string.unlock)
        awaitText(R.string.error_password)
        // Emptied: the label is back in the place of the text.
        field.assertIsFocused()
        field.performTextInput(TestVaults.PASSWORD)
        tap(R.string.unlock)
        await { session.state.value is SessionState.Open }
    }

    @Test fun doubleTapUnlocksOnce() {
        showLocked()
        type(R.string.master_password, "falsch")
        val before = file.reads
        val button = node(R.string.unlock)
        button.performClick()
        button.runCatching { performClick() }
        awaitText(R.string.error_password)
        assertEquals(before + 1, file.reads)
    }

    @Test fun reasonForPasswordIsShown() {
        file.content = VaultCodec.encode(TestVaults.empty())
        onMain { session.connect(location, TestVaults.PASSWORD); session.lock() }
        enableFingerprint(boot = 0)
        show()
        awaitText(R.string.reason_restarted)
        enableFingerprint(unlockedAt = Instant.now().minusSeconds(15 * 86400L))
        awaitText(R.string.reason_two_weeks)
        assertEquals(0, fingerprint.opened)
        assertFalse(isShown(R.string.unlock_fingerprint))
    }

    @Test fun fingerprintStartsByItself() {
        file.content = VaultCodec.encode(TestVaults.empty())
        onMain { session.connect(location, TestVaults.PASSWORD); session.lock() }
        enableFingerprint()
        fingerprint.next = FingerprintResult.Password(TestVaults.PASSWORD)
        show()
        await { session.state.value is SessionState.Open }
        assertEquals(1, fingerprint.opened)
    }

    @Test fun changedFingerNeedsMasterPassword() {
        file.content = VaultCodec.encode(TestVaults.empty())
        onMain { session.connect(location, TestVaults.PASSWORD); session.lock() }
        enableFingerprint()
        fingerprint.next = FingerprintResult.Invalidated
        show()
        awaitText(R.string.error_fingerprint_changed)
        assertNull(settings.now.sealedPassword)
        assertTrue(session.state.value is SessionState.Locked)
    }
}
