package eu.clearpass.app.ui

import android.net.Uri
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import eu.clearpass.app.FakeVaultFile
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.store.KeepReason
import eu.clearpass.app.title
import eu.clearpass.app.ui.sync.bannerFor
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.KdfTuning
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.withMasterPassword
import java.time.Instant
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTest : UiTest() {
    private fun add(title: String = "Neu") = onMain { session.edit { now -> addEntry(root.uuid, EntryDraft(title, "", "", "", ""), now).first } }

    @Test fun everyKeepReasonHasTextAndButton() {
        show()
        for (reason in KeepReason.entries) for (lost in listOf(true, false)) {
            val banner = checkNotNull(bannerFor(SyncState.Waiting(reason, lost), needsOldPassword = false)) { reason }
            assertTrue(text(banner.text).isNotEmpty())
            assertTrue("$reason", banner.actions.isNotEmpty())
        }
        assertNull(bannerFor(SyncState.InFile, needsOldPassword = false))
        assertTrue(bannerFor(SyncState.NotStored, needsOldPassword = false)!!.actions.isNotEmpty())
        assertTrue(bannerFor(SyncState.InFile, needsOldPassword = true)!!.actions.isNotEmpty())
    }

    @Test fun retryClearsBanner() {
        showOpen(TestVaults.empty())
        file.offline = true
        add()
        awaitText(R.string.sync_waiting)
        file.offline = false
        tap(R.string.sync_retry)
        awaitSync(SyncState.InFile)
        await { !isShown(R.string.sync_waiting) }
    }

    @Test fun returningToAppRetriesWaitingSave() {
        showOpen(TestVaults.empty())
        file.offline = true
        add()
        awaitText(R.string.sync_waiting)
        file.offline = false
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        awaitSync(SyncState.InFile)
    }

    @Test fun replacingFileAsksFirst() {
        showOpen(TestVaults.empty())
        val damaged = ByteArray(100)
        file.content = damaged
        add()
        awaitText(R.string.sync_damaged)
        tap(R.string.sync_replace)
        awaitText(R.string.sync_replace_question)
        tap(R.string.cancel)
        assertArrayEquals(damaged, file.content)
        tap(R.string.sync_replace)
        awaitText(R.string.sync_replace_question)
        compose.onNode(hasText(text(R.string.sync_replace)) and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        awaitSync(SyncState.InFile)
        assertEquals(listOf("Neu"), inFile().allEntries().map { it.title })
    }

    @Test fun newFilePasswordIsAskedFor() {
        showOpen(TestVaults.empty())
        file.content = VaultCodec.encode(inFile().withMasterPassword("neu", Instant.now()))
        add()
        tap(R.string.sync_new_password)
        type(R.string.file_password, "falsch")
        tap(R.string.ok)
        awaitText(R.string.file_password_wrong)
        type(R.string.file_password, "neu")
        tap(R.string.ok)
        awaitSync(SyncState.InFile)
        assertEquals(1, inFile("neu").allEntries().size)
    }

    @Test fun otherVaultIsRefusedWithMessage() {
        showOpen(TestVaults.empty())
        file.offline = true
        add()
        val other = FakeVaultFile(TestVaults.bytes("keepassxc")).also { files["content://test/andere"] = it }
        pick = Uri.parse("content://test/andere")
        tap(R.string.sync_reselect)
        awaitText(R.string.other_vault)
        assertEquals(0, other.writes)
        assertEquals(location, settings.now.location)
    }

    @Test fun reselectedFileGetsTheChanges() {
        showOpen(TestVaults.empty())
        file.offline = true
        file.accessLost = true
        add()
        awaitText(R.string.sync_access_lost)
        val copy = FakeVaultFile(file.content).also { files["content://test/neu"] = it }
        pick = Uri.parse("content://test/neu")
        tap(R.string.sync_reselect)
        awaitSync(SyncState.InFile)
        assertEquals(1, VaultCodec.decode(copy.content, TestVaults.credentials).allEntries().size)
    }

    @Test fun unknownDataDialogBeforeEditor() {
        showOpen(TestVaults.bytes("unknown-xml"))
        val before = file.content
        tapIcon(R.string.add)
        tap(R.string.new_entry)
        awaitText(R.string.unknown_text)
        assertTrue(isShown("Entry/UnbekanntesFeld"))
        tap(R.string.unknown_keep)
        await { !isShown(R.string.unknown_text) }
        assertNull(session.editor.value)
        assertArrayEquals(before, file.content)
        tapIcon(R.string.add)
        tap(R.string.new_entry)
        // What the user wanted to do goes on after agreeing.
        tap(R.string.unknown_save)
        awaitText(R.string.title)
        assertTrue(session.editor.value != null)
        assertArrayEquals(before, file.content)
    }

    @Test fun oldPasswordQuestionComesBackInsteadOfTheFilePicker() {
        lockedWithOldPending()
        show()
        tap(R.string.old_password_later)
        onMain { services.navigator.open(Screen.Settings) }
        await { isShown(R.string.old_password_banner) }
        scrollAndTap(R.string.sync_reselect)
        awaitText(R.string.old_password_text)
        assertEquals(0, picks)
        tap(R.string.old_password_later)
        onMain { services.navigator.open(Screen.ChangePassword) }
        type(R.string.change_current, "neu")
        type(R.string.change_new, "ein neues Passwort")
        type(R.string.password_repeat, "ein neues Passwort")
        scrollAndTap(R.string.change_button)
        awaitText(R.string.old_password_text)
    }

    @Test fun cancellingTheFilePasswordKeepsAccess() {
        showOpen(TestVaults.empty())
        file.content = VaultCodec.encode(inFile().withMasterPassword("neu", Instant.now()))
        add()
        awaitText(R.string.sync_password_changed)
        pick = Uri.parse(location.uri)
        onMain { services.navigator.open(Screen.Settings) }
        scrollAndTap(R.string.sync_reselect)
        awaitText(R.string.file_password)
        tap(R.string.cancel)
        compose.waitForIdle()
        assertEquals(emptyList<String>(), released)
    }

    @Test fun oldPasswordIsAskedFor() {
        lockedWithOldPending()
        show()
        awaitText(R.string.old_password_text)
        type(R.string.old_password, "falsch")
        tap(R.string.old_password_use)
        awaitText(R.string.old_password_wrong)
        type(R.string.old_password, TestVaults.PASSWORD)
        tap(R.string.old_password_use)
        await { file.writes > 0 && inFile("neu").allEntries().size == 1 }
        awaitSync(SyncState.InFile)
        assertFalse(open.needsOldPassword)
    }

    /** Opened with the new password while changes are still protected with the old one. */
    private fun lockedWithOldPending() {
        file.content = VaultCodec.encode(TestVaults.empty())
        onMain { session.connect(location, TestVaults.PASSWORD) }
        file.offline = true
        add()
        awaitSync(SyncState.Waiting(KeepReason.UNREACHABLE, false))
        file.offline = false
        file.content = VaultCodec.encode(inFile().withMasterPassword("neu", Instant.now()))
        onMain { session.lock(); session.unlock("neu") }
    }

    private fun slowVault() = VaultCodec.create("Test", TestVaults.credentials, KdfTuning.newParameters(12))

    @Test fun slowVaultIsOfferedOnce() {
        unlockMillis = 6000
        showOpen(slowVault())
        awaitText(R.string.faster_title)
        assertTrue(isShown(text(R.string.faster_text, 6, 1)))
        tap(R.string.faster_no)
        await { settings.now.fasterUnlockDeclined }
        onMain { session.lock(); session.unlock(TestVaults.PASSWORD) }
        compose.waitForIdle()
        assertFalse(isShown(R.string.faster_title))
    }

    @Test fun fasterUnlockIsSaved() {
        unlockMillis = 6000
        showOpen(slowVault())
        tap(R.string.faster_yes)
        awaitSync(SyncState.InFile)
        await { file.writes == 1 }
        val kdf = (inFile().db as app.keemobile.kotpass.database.KeePassDatabase.Ver4x).header.kdfParameters as app.keemobile.kotpass.database.header.KdfParameters.Argon2
        assertEquals(3uL, kdf.iterations)
    }
}
