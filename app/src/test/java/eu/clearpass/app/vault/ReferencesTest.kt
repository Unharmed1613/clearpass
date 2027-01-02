package eu.clearpass.app.vault

import eu.clearpass.app.TestVaults
import java.time.Instant
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class ReferencesTest {
    private val now = Instant.parse("2027-01-02T10:00:00Z")

    private fun Vault.add(title: String, user: String = "", password: String = "", notes: String = "", more: Map<String, String> = emptyMap()) =
        addEntry(root.uuid, EntryDraft(title, user, password, "", notes), now, more)

    private fun UUID.inRef() = toString().replace("-", "").uppercase()

    private fun Vault.filled(id: UUID) = filledDraft(entry(id)!!)

    /** What KeePass and KeePassXC write when an entry is cloned "with references". */
    @Test fun aCloneShowsUserNameAndPasswordOfTheOriginal() {
        val (one, original) = TestVaults.empty().add("Bank", "me", "geheim")
        val (two, clone) = one.add("Bank shop", "{REF:U@I:${original.inRef()}}", "{REF:P@I:${original.inRef()}}")
        assertEquals("me", two.filled(clone).userName)
        assertEquals("geheim", two.filled(clone).password)
        assertEquals("Bank shop", two.filled(clone).title)
    }

    @Test fun findsByTitleOrOwnFieldAndIgnoresCase() {
        val (one, _) = TestVaults.empty().add("Bank", "me", "geheim", more = mapOf("Kunde" to "4711"))
        val (two, id) = one.add("Other", "{ref:u@t:bank}", "{REF:P@O:4711}", "{REF:N@T:Nothing}")
        assertEquals("me", two.filled(id).userName)
        assertEquals("geheim", two.filled(id).password)
        assertEquals("{REF:N@T:Nothing}", two.filled(id).notes)
    }

    @Test fun ownFieldsAreInsertedFromTheEntryTheyBelongTo() {
        val (one, _) = TestVaults.empty().add("Bank", password = "{S:Pin}-x", more = mapOf("Pin" to "1234"))
        val (two, id) = one.add("Other", "{S:Missing}", "{REF:P@T:Bank}")
        assertEquals("1234-x", two.filled(id).password)
        assertEquals("{S:Missing}", two.filled(id).userName)
    }

    @Test(timeout = 10_000) fun referencesInACircleEnd() {
        val (vault, id) = TestVaults.empty().add("Loop", password = "{REF:P@T:Loop}".repeat(20))
        vault.filled(id)
    }

    @Test fun editingKeepsTheReference() {
        val (one, _) = TestVaults.empty().add("Bank", "me", "geheim")
        val (two, id) = one.add("Other", password = "{REF:P@T:Bank}")
        assertEquals("{REF:P@T:Bank}", two.entry(id)!!.toDraft().password)
    }
}
