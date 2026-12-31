package eu.clearpass.app.autofill

import app.keemobile.kotpass.constants.BasicField
import app.keemobile.kotpass.models.EntryValue
import eu.clearpass.app.TestVaults
import eu.clearpass.app.entryTitled
import eu.clearpass.app.title
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.recycleEntry
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private const val CHROME = "F0:FD:6C:5B:41:0F:25:CB:25:C3:B5:33:46:C8:97:2F:AE:30:F8:EE:74:11:DF:91:04:80:AD:6B:2D:60:DB:83"
private const val SIG = "01:23"
private const val OTHER = "FE:DC"

class FillTargetTest {
    private val now = Instant.parse("2026-12-31T10:00:00Z")
    private val app = FillTarget.App("com.bank", setOf(SIG))
    private fun Vault.entry(title: String, url: String = "", user: String = "me") = addEntry(root.uuid, EntryDraft(title, user, "geheim-$title", url, ""), now)
    private fun Vault.titles(target: FillTarget) = matches(target).map { it.title }

    @Test fun aWebsiteCountsOnlyFromAKnownBrowser() {
        assertEquals(FillTarget.Web("bank.example", true), targetOf("com.android.chrome", setOf(CHROME), "www.bank.example", "https"))
        assertEquals(FillTarget.App("com.android.chrome", setOf(OTHER)), targetOf("com.android.chrome", setOf(OTHER), "bank.example", "https"))
        assertEquals(FillTarget.App("com.evil", setOf(CHROME)), targetOf("com.evil", setOf(CHROME), "bank.example", "https"))
    }

    @Test fun onlyHttpsIsSecure() {
        assertEquals(FillTarget.Web("bank.example", false), targetOf("com.android.chrome", setOf(CHROME), "bank.example", "http"))
        assertEquals(FillTarget.Web("bank.example", false), targetOf("com.android.chrome", setOf(CHROME), "bank.example", null))
    }

    @Test fun withoutSignatureOrAddressThereIsNothingToFill() {
        assertNull(targetOf("com.bank", emptySet(), null, null))
        assertNull(targetOf("com.android.chrome", setOf(CHROME), null, null))
    }

    @Test fun findsEntriesForAWebsite() {
        var vault = TestVaults.empty().entry("Sub", "https://bank.example").first.entry("Exakt", "login.bank.example/x").first
        vault = vault.entry("Falsch", "https://bank.example.evil.com").first.entry("Ohne").first
        assertEquals(listOf("Exakt", "Sub"), vault.titles(FillTarget.Web("login.bank.example", true)))
        assertEquals(listOf("Sub"), vault.titles(FillTarget.Web("bank.example", true)))
        val sub = vault.entryTitled("Sub")
        assertEquals(Check.FITS, sub.check(FillTarget.Web("bank.example", true)))
        assertEquals(Check.INSECURE, sub.check(FillTarget.Web("bank.example", false)))
        assertEquals(Check.OTHER_SITE, sub.check(FillTarget.Web("evil.com", true)))
        assertEquals(Check.OTHER_SITE, vault.entryTitled("Ohne").check(FillTarget.Web("evil.com", true)))
    }

    @Test fun theRecycleBinIsNeverUsed() {
        val (vault, id) = TestVaults.empty().entry("Weg", "https://bank.example")
        assertEquals(emptyList<String>(), vault.recycleEntry(id, now).titles(FillTarget.Web("bank.example", true)))
    }

    @Test fun anAppGetsOnlyWhatItIsLinkedWith() {
        val (vault, id) = TestVaults.empty().entry("Bank", "https://bank.com")
        assertEquals(Check.LINK_APP, vault.entryTitled("Bank").check(app))
        assertEquals(emptyList<String>(), vault.titles(app))
        val linked = vault.linkApp(id, AppLink("com.bank", setOf(SIG)), now)
        assertEquals(listOf("Bank"), linked.titles(app))
        assertEquals(Check.FITS, linked.entryTitled("Bank").check(app))
        val fake = FillTarget.App("com.bank", setOf(OTHER))
        assertEquals(emptyList<String>(), linked.titles(fake))
        assertEquals(Check.OTHER_SIGNATURE, linked.entryTitled("Bank").check(fake))
        assertThrows(IllegalArgumentException::class.java) { linked.linkApp(id, AppLink("com.bank", setOf(OTHER)), now) }
    }

    @Test fun aLinkWithoutSignatureIsConfirmedOnce() {
        val (vault, id) = TestVaults.empty().entry("Bank")
        val linked = vault.linkApp(id, AppLink("com.bank", emptySet()), now)
        assertEquals(Check.CONFIRM_APP, linked.entryTitled("Bank").check(app))
        assertEquals(listOf("Bank"), linked.titles(app))
        val confirmed = linked.linkApp(id, AppLink("com.bank", setOf(SIG)), now)
        assertEquals(listOf(AppLink("com.bank", setOf(SIG))), confirmed.entryTitled("Bank").appLinks())
    }

    @Test fun linksAreStoredLikeInKeePassDx() {
        val (vault, id) = TestVaults.empty().entry("Bank")
        val linked = vault.linkApp(id, AppLink("com.bank", setOf(SIG, OTHER)), now).linkApp(id, AppLink("com.zwei", setOf(OTHER)), now)
        val fields = TestVaults.reopen(linked).entryTitled("Bank").fields
        assertEquals("com.bank", fields["AndroidApp"]?.content)
        assertEquals("$SIG##SIG##$OTHER", fields["AndroidApp Signature"]?.content)
        assertEquals("com.zwei", fields["AndroidApp_1"]?.content)
        assertEquals(OTHER, fields["AndroidApp Signature_1"]?.content)
        assertTrue(fields[BasicField.Password.key] is EntryValue.Encrypted)
        assertEquals("geheim-Bank", fields.password?.content)
        assertSame(linked, linked.linkApp(id, AppLink("com.zwei", setOf(OTHER)), now))
    }

    @Test fun anAppCanBeUnlinkedAndItsPlaceUsedAgain() {
        val (vault, id) = TestVaults.empty().entry("Bank")
        val linked = vault.linkApp(id, AppLink("com.bank", setOf(SIG)), now).linkApp(id, AppLink("com.zwei", setOf(OTHER)), now)
        val without = linked.unlinkApp(id, "com.bank", now)
        assertEquals(listOf("com.zwei"), without.entryTitled("Bank").appLinks().map { it.packageName })
        assertEquals("com.drei", without.linkApp(id, AppLink("com.drei", setOf(SIG)), now).entryTitled("Bank").fields["AndroidApp"]?.content)
    }
}
