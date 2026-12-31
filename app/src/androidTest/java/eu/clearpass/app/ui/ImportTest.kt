package eu.clearpass.app.ui

import android.net.Uri
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.entryTitled
import eu.clearpass.app.secret
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.addEntry
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportTest : UiTest() {
    private fun start() {
        showOpen(TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("Bank", "me", "geheim", "https://bank.example", ""), Instant.EPOCH) }.first)
        onMain { services.navigator.open(Screen.Settings) }
        scrollAndTap(R.string.import_title)
    }

    private fun choose(content: String?, button: Int = R.string.import_choose) {
        pick = Uri.parse("content://test/export")
        if (content != null) exports["content://test/export"] = content.toByteArray()
        scrollAndTap(button)
    }

    private fun count(id: Int, n: Int) = compose.activity.resources.getQuantityString(id, n, n)

    @Test fun showsWhatIsInTheFileBeforeAddingIt() {
        start()
        choose("name,url,username,password,note\nBank,https://bank.example/login,me,geheim,\nA,https://a.example/,me,eins,\nB,https://b.example/,me,zwei,\n")
        awaitText(count(R.plurals.import_new, 2))
        assertTrue(isShown(count(R.plurals.import_known, 1)))
        assertFalse(isShown("eins"))
        assertEquals(1, open.vault.allEntries().size)
        scrollAndTap(R.string.import_add)
        awaitText(R.string.import_delete)
        assertTrue(isShown(count(R.plurals.import_added, 2)))
        await { inFile().allEntries().size == 3 }
        assertEquals("zwei", inFile().entryTitled("B").secret)
        scrollAndTap(R.string.import_finish)
        awaitText("A")
    }

    @Test fun saysWhyAFileDoesNotWorkAndTakesAnother() {
        start()
        choose("Hallo")
        awaitText(R.string.import_unknown)
        choose("""{"encrypted":true}""")
        awaitText(R.string.import_encrypted)
        choose("name,url,username,password\n")
        awaitText(R.string.import_empty)
        exports.clear()
        choose(null)
        awaitText(R.string.import_unreadable)
        choose("name,url,username,password\nBank,https://bank.example/,me,geheim\n")
        awaitText(R.string.import_all_known)
        assertFalse(isShown(R.string.import_add))
        choose("name,url,username,password\nNeu,https://neu.example/,me,geheim\n", R.string.import_choose_other)
        awaitText(count(R.plurals.import_new, 1))
        assertEquals(1, open.vault.allEntries().size)
    }

    @Test fun lockingForgetsTheFile() {
        start()
        choose("name,url,username,password\nNeu,https://neu.example/,me,geheim\n")
        awaitText(count(R.plurals.import_new, 1))
        onMain { session.lock() }
        type(R.string.master_password, TestVaults.PASSWORD)
        tap(R.string.unlock)
        await { session.state.value is eu.clearpass.app.session.SessionState.Open }
        compose.waitForIdle()
        assertFalse(isShown(R.string.import_add))
    }
}
