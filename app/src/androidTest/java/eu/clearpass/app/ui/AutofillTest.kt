package eu.clearpass.app.ui

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextInput
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.autofill.AppLink
import eu.clearpass.app.autofill.ChromeState
import eu.clearpass.app.autofill.FillIds
import eu.clearpass.app.autofill.FillTarget
import eu.clearpass.app.autofill.Login
import eu.clearpass.app.autofill.appLinks
import eu.clearpass.app.autofill.linkApp
import eu.clearpass.app.entryTitled
import eu.clearpass.app.secret
import eu.clearpass.app.session.UnlockResult
import eu.clearpass.app.ui.autofill.AutofillTask
import eu.clearpass.app.ui.autofill.AutofillUi
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.VaultCodec
import eu.clearpass.app.vault.addEntry
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutofillTest : UiTest() {
    private val now = Instant.parse("2026-12-31T10:00:00Z")
    private val site = FillTarget.Web("bank.example", true)
    private val app = FillTarget.App("com.bank", setOf("01:23"))
    private var filled: String? = null
    private var saved = 0
    private var closed = 0

    private fun vault(link: AppLink? = null): Vault {
        val (vault, id) = TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("Bank", "me", "geheim", "https://bank.example", ""), now) }
        return if (link == null) vault else vault.linkApp(id, link, now)
    }

    private fun Vault.and(title: String) = addEntry(root.uuid, EntryDraft(title, "du", "auch geheim", "https://bank.example", ""), now).first

    private fun start(vault: Vault, task: AutofillTask, locked: Boolean = false, beforeShown: () -> Unit = {}) {
        file.content = VaultCodec.encode(vault)
        onMain {
            check(session.connect(location, TestVaults.PASSWORD) == UnlockResult.Ok)
            if (locked) session.lock()
        }
        beforeShown()
        show { AutofillUi(services, task, "Bank-App", { login, _ -> filled = "${login.userName}/${login.password}" }, { saved++ }, { closed++ }) }
        compose.waitForIdle()
    }

    private fun fill(target: FillTarget) = AutofillTask.Fill(target, FillIds(null, null), null)

    @Test fun unlockingFillsInTheOnlyFittingEntry() {
        start(vault(), fill(site), locked = true)
        assertNull(filled)
        type(R.string.master_password, TestVaults.PASSWORD)
        tap(R.string.unlock)
        await { filled == "me/geheim" }
    }

    @Test fun ofSeveralTheUserPicksOne() {
        start(vault().and("Zweites"), fill(site))
        assertNull(filled)
        tap("Zweites")
        await { filled == "du/auch geheim" }
    }

    @Test fun anUnencryptedPageIsAskedAboutFirst() {
        start(vault(), fill(site.copy(secure = false)))
        awaitText(R.string.fill_anyway)
        assertNull(filled)
        tap(R.string.fill_anyway)
        await { filled == "me/geheim" }
    }

    private fun searchBank() {
        awaitText(R.string.fill_none)
        compose.onNode(hasSetTextAction()).performTextInput("Bank")
        tap("me")
    }

    @Test fun anotherWebsiteGetsAWarningAndNothingIsRemembered() {
        start(vault(), fill(FillTarget.Web("evil.com", true)))
        searchBank()
        awaitText(R.string.fill_other_site_title)
        assertNull(filled)
        tap(R.string.fill_anyway)
        await { filled == "me/geheim" }
        assertEquals("https://bank.example", open.vault.entryTitled("Bank").fields.url?.content)
        assertEquals(0, file.writes)
    }

    @Test fun anAppIsLinkedTheFirstTime() {
        start(vault(), fill(app))
        searchBank()
        awaitText(R.string.fill_link_title)
        assertNull(filled)
        tap(R.string.fill_link_yes)
        await { filled == "me/geheim" }
        assertEquals(listOf(AppLink("com.bank", setOf("01:23"))), open.vault.entryTitled("Bank").appLinks())
    }

    @Test fun aFakeAppGetsNothingEvenIfTheUserPicksTheEntry() {
        start(vault(AppLink("com.bank", setOf("FE:DC"))), fill(app))
        searchBank()
        awaitText(text(R.string.fill_fake, "Bank-App"))
        assertFalse(isShown(R.string.fill_link_yes))
        assertFalse(isShown(R.string.fill_anyway))
        tap(R.string.ok)
        assertNull(filled)
        assertEquals(setOf("FE:DC"), open.vault.entryTitled("Bank").appLinks().single().signatures)
    }

    @Test fun neverFillInHere() {
        start(vault().and("Zweites"), fill(site))
        tapIcon(R.string.menu)
        tap(R.string.fill_never)
        await { closed == 1 && settings.now.neverFill == setOf("web:bank.example") }
        assertNull(filled)
    }

    @Test fun aNewLoginIsSavedAfterUnlocking() {
        start(TestVaults.empty(), AutofillTask.Save(app, Login("me", "neu")), locked = true)
        type(R.string.master_password, TestVaults.PASSWORD)
        tap(R.string.unlock)
        await { saved == 1 }
        val entry = open.vault.entryTitled("Bank-App")
        assertEquals("neu", entry.secret)
        assertEquals("com.bank", entry.appLinks().single().packageName)
    }

    @Test fun savedIsSaidOnlyWhenItIsStored() {
        val writing = CompletableDeferred<Unit>()
        file.beforeWrite = { writing.await() }
        start(vault(), AutofillTask.Save(site, Login("me", "neu")))
        await { open.vault.entryTitled("Bank").secret == "neu" }
        compose.waitForIdle()
        assertEquals(0, saved)
        writing.complete(Unit)
        await { saved == 1 }
    }

    @Test fun ifItCannotBeStoredTheUserIsTold() {
        start(vault(), AutofillTask.Save(site, Login("me", "neu"))) {
            // As if the device were full.
            File(folder.root, location.dir).let { it.deleteRecursively(); it.writeText("in the way") }
        }
        awaitText(R.string.sync_not_stored)
        assertEquals(0, saved)
    }

    @Test fun aChangedPasswordReplacesTheOldOne() {
        start(vault().and("Zweites"), AutofillTask.Save(site, Login("me", "neu")))
        await { saved == 1 }
        assertEquals("neu", open.vault.entryTitled("Bank").secret)
        assertEquals(2, open.vault.allEntries().size)
    }

    @Test fun ifUnclearTheUserSaysWhichEntryIsMeant() {
        start(vault().and("Zweites"), AutofillTask.Save(site, Login("", "neu")))
        awaitText(R.string.save_which)
        assertEquals(0, saved)
        tap("Zweites")
        await { saved == 1 }
        assertEquals("neu", open.vault.entryTitled("Zweites").secret)
        assertEquals("geheim", open.vault.entryTitled("Bank").secret)
    }

    @Test fun setupShowsWhatIsMissing() {
        settings.data.value = settings.now.copy(neverFill = setOf("app:com.x", "web:evil.com"))
        showOpen(vault())
        onMain { services.navigator.open(Screen.Settings) }
        scrollAndTap(R.string.set_fill_row)
        awaitText(R.string.fill_android_off)
        assertTrue(isShown(R.string.fill_chrome_off))
        assertTrue(isShown("App com.x"))
        tapIcon(R.string.fill_never_remove)
        await { settings.now.neverFill == setOf("web:evil.com") }
        setup.active = true
        setup.chrome = ChromeState.ON
        goBack()
        scrollAndTap(R.string.set_fill_row)
        awaitText(R.string.fill_android_on)
        assertTrue(isShown(R.string.fill_chrome_on))
    }

    @Test fun aLinkCanBeRemovedInTheEntry() {
        showOpen(vault(AppLink("com.bank", setOf("01:23"))))
        tap("Bank")
        awaitText("App com.bank")
        tapIcon(R.string.unlink)
        tap(R.string.unlink)
        await { open.vault.entryTitled("Bank").appLinks().isEmpty() }
    }
}
