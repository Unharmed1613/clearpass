package eu.clearpass.app.autofill

import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.entryTitled
import eu.clearpass.app.secret
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.toDraft
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class SaveLoginTest {
    private val now = Instant.parse("2026-12-31T10:00:00Z")
    private val site = FillTarget.Web("bank.example", true)
    private fun Vault.account(user: String, password: String) = addEntry(root.uuid, EntryDraft("Bank $user", user, password, "https://bank.example", ""), now)

    @Test fun anUnknownLoginIsAdded() {
        val vault = TestVaults.empty()
        assertEquals(SavePlan.Add, vault.planSave(site, Login("me", "neu")))
        val added = vault.addLogin(site, Login("me", "neu"), "", now).allEntries().single()
        assertEquals(EntryDraft("bank.example", "me", "neu", "https://bank.example", ""), added.toDraft())
        assertEquals(0, added.history.size)
        assertEquals("http://bank.example", vault.addLogin(site.copy(secure = false), Login("me", "neu"), "", now).allEntries().single().toDraft().url)
    }

    @Test fun aNewLoginOfAnAppIsLinkedWithIt() {
        val app = FillTarget.App("com.bank", setOf("01:23"))
        val entry = TestVaults.empty().addLogin(app, Login("me", "neu"), "Bank", now).entryTitled("Bank")
        assertEquals(Check.FITS, entry.check(app))
        assertEquals("", entry.toDraft().url)
        assertEquals(0, entry.history.size)
    }

    @Test fun aChangedPasswordReplacesTheOldOne() {
        val (vault, id) = TestVaults.empty().account("Me@bank.example", "alt")
        assertEquals(SavePlan.Update(id), vault.planSave(site, Login("me@bank.example", "neu")))
        val entry = vault.updateLogin(id, Login("me@bank.example", "neu"), now).entry(id)!!
        assertEquals("neu", entry.secret)
        assertEquals("Me@bank.example", entry.toDraft().userName)
        assertEquals("alt", entry.history.single().secret)
    }

    @Test fun whatIsAlreadyInTheVaultIsNotAskedAbout() {
        val vault = TestVaults.empty().account("me", "alt").first
        assertEquals(SavePlan.Known, vault.planSave(site, Login("me", "alt")))
        assertEquals(SavePlan.Known, vault.planSave(site, Login("", "alt")))
    }

    /** A page could otherwise have a reference saved for itself and get another password filled in next time. */
    @Test fun aReferenceTypedIntoAPageIsNotSaved() {
        val vault = TestVaults.empty()
        assertEquals(SavePlan.Known, vault.planSave(site, Login("me", "{REF:P@T:Bank}")))
        assertEquals(SavePlan.Known, vault.planSave(site, Login("{ref:p@t:bank}", "neu")))
        assertEquals(SavePlan.Known, vault.planSave(site, Login("me", "{S:Pin}")))
    }

    @Test fun anotherUserNameIsAnotherEntry() =
        assertEquals(SavePlan.Add, TestVaults.empty().account("me", "alt").first.planSave(site, Login("du", "neu")))

    @Test fun asksIfItIsNotClearWhichEntryIsMeant() {
        val (one, a) = TestVaults.empty().account("me", "alt")
        assertEquals(SavePlan.Ask(listOf(a)), one.planSave(site, Login("", "neu")))
        val (two, b) = one.account("me", "auch alt")
        assertEquals(SavePlan.Ask(listOf(a, b)), two.planSave(site, Login("me", "neu")))
    }

    /** The shop can have an account of its own with the same user name. */
    @Test fun aSubdomainNeverReplacesByItself() {
        val (vault, id) = TestVaults.empty().account("me", "alt")
        assertEquals(SavePlan.Ask(listOf(id)), vault.planSave(FillTarget.Web("shop.bank.example", true), Login("me", "neu")))
    }

    /** Whoever listens in on an unencrypted page could otherwise replace a password. */
    @Test fun anUnencryptedPageNeverReplacesByItself() {
        val (vault, id) = TestVaults.empty().account("me", "alt")
        assertEquals(SavePlan.Ask(listOf(id)), vault.planSave(site.copy(secure = false), Login("me", "neu")))
    }
}
