package eu.clearpass.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.printToString
import androidx.compose.ui.unit.LayoutDirection
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.allEntries
import eu.clearpass.app.entryTitled
import eu.clearpass.app.importing.ImportedEntry
import eu.clearpass.app.importing.addImported
import eu.clearpass.app.secret
import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.title
import eu.clearpass.app.ui.entry.PasswordRow
import eu.clearpass.app.ui.entry.TextRow
import eu.clearpass.app.ui.theme.ClearPassTheme
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.addEntry
import eu.clearpass.app.vault.addFolder
import eu.clearpass.app.vault.deleteEntryForever
import eu.clearpass.app.vault.recycleEntry
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private val now = Instant.parse("2027-01-02T09:00:00Z")

/** A bank in the folder "Geld" and a shop at the top. */
private fun sample(): Vault {
    val empty = TestVaults.empty()
    val (withFolder, folder) = empty.addFolder(empty.root.uuid, "Geld", now)
    return withFolder.addEntry(folder, EntryDraft("Bank", "erika", "geheim-bank", "https://bank.example", ""), now).first
        .addEntry(empty.root.uuid, EntryDraft("Laden", "max", "geheim-laden", "javascript:alert(1)", "Kundennummer 7"), now).first
}

class VaultTest : UiTest() {
    @Test fun lockedShowsNoVaultContent() {
        showOpen(sample())
        awaitText("Laden")
        tap("Laden")
        awaitText("max")
        onMain { session.lock() }
        awaitText(R.string.unlock)
        for (secret in listOf("Laden", "max", "Geld", "geheim")) assertFalse(secret, isShown(secret))
    }

    @Test fun searchFindsAcrossFolders() {
        showOpen(sample())
        awaitText("Geld")
        assertFalse(isShown("Bank"))
        compose.onNode(hasSetTextAction()).performTextInput("erika")
        awaitText("Bank")
        awaitText("Geld")
        assertFalse(isShown("Laden"))
        compose.onNode(hasSetTextAction()).performTextReplacement("geheim-bank")
        awaitText(R.string.search_nothing)
    }

    @Test fun emptyVaultSaysWhatToDo() {
        showOpen(TestVaults.empty())
        awaitText(R.string.vault_empty)
    }

    @Test fun addsRenamesAndRecyclesFolder() {
        showOpen(TestVaults.empty())
        tapIcon(R.string.add)
        tap(R.string.new_folder)
        type(R.string.folder_name, "Arbeit")
        tap(R.string.save)
        tap("Arbeit")
        tapIcon(R.string.menu)
        tap(R.string.folder_rename)
        compose.onNode(hasText("Arbeit") and hasSetTextAction()).performTextReplacement("Büro")
        tap(R.string.save)
        awaitText("Büro")
        tapIcon(R.string.menu)
        tap(R.string.folder_recycle)
        await { open.vault.root.groups.none { it.name == "Büro" } }
        awaitText(R.string.undo)
        tap(R.string.undo)
        await { open.vault.root.groups.any { it.name == "Büro" } }
    }

    @Test fun vanishedEntryIsLeft() {
        showOpen(sample())
        tap("Laden")
        awaitText("max")
        onMain { session.edit { deleteEntryForever(entryTitled("Laden").uuid, it) } }
        await { !isShown("max") }
        awaitText("Geld")
    }

    @Test fun thousandEntriesScroll() {
        var vault = TestVaults.empty()
        val root = vault.root
        val template = vault.addEntry(root.uuid, EntryDraft("x", "", "", "", ""), now).first.allEntries().single()
        val entries = (1..1000).map { i ->
            val fields = template.fields + ("Title" to app.keemobile.kotpass.models.EntryValue.Plain("Eintrag %04d".format(i)))
            template.copy(uuid = java.util.UUID.randomUUID(), fields = fields)
        }
        vault = vault.with((vault.db as app.keemobile.kotpass.database.KeePassDatabase.Ver4x).let { it.copy(content = it.content.copy(group = root.copy(entries = entries))) })
        showOpen(vault)
        awaitText("Eintrag 0001")
        assertTrue(compose.onAllNodesWithText("Eintrag", substring = true).fetchSemanticsNodes().size < 100)
        val start = System.nanoTime()
        compose.onNode(hasSetTextAction()).performTextInput("0977")
        awaitText("Eintrag 0977")
        // One second on a phone. The emulator shares the computer with other work.
        assertTrue(System.nanoTime() - start < 4_000_000_000)
    }

    @Test fun recycleUndoRestore() {
        showOpen(sample())
        tap("Laden")
        tapIcon(R.string.menu)
        tap(R.string.recycle)
        tap(R.string.undo)
        await { !open.vault.isInRecycleBin(open.vault.entryTitled("Laden").uuid) }
        tap("Laden")
        tapIcon(R.string.menu)
        tap(R.string.recycle)
        await { open.vault.isInRecycleBin(open.vault.entryTitled("Laden").uuid) }
        tapIcon(R.string.menu)
        tap(R.string.recycle_bin)
        tap("Laden")
        tapIcon(R.string.menu)
        tap(R.string.restore)
        await { !open.vault.isInRecycleBin(open.vault.entryTitled("Laden").uuid) }
    }

    @Test fun emptyingBinAsksFirst() {
        showOpen(sample())
        onMain { session.edit { recycleEntry(entryTitled("Laden").uuid, it) } }
        tapIcon(R.string.menu)
        tap(R.string.recycle_bin)
        awaitText("Laden")
        tap(R.string.bin_clear)
        awaitText(R.string.bin_clear_question)
        tap(R.string.cancel)
        assertTrue(open.vault.allEntries().any { it.title == "Laden" })
        tap(R.string.bin_clear)
        tap(R.string.delete_forever)
        await { open.vault.allEntries().none { it.title == "Laden" } }
        awaitText(R.string.bin_empty)
    }
}

class EntryTest : UiTest() {
    private fun replace(label: Int, text: String) = compose.onNode(hasText(text(label)) and hasSetTextAction()).performTextReplacement(text)

    @Test fun addEditAndSeeHistory() {
        showOpen(TestVaults.empty())
        tapIcon(R.string.add)
        tap(R.string.new_entry)
        type(R.string.title, "Post")
        type(R.string.password, "eins")
        tap(R.string.save)
        awaitSync(SyncState.InFile)
        assertEquals("eins", inFile().entryTitled("Post").secret)
        tap("Post")
        tapIcon(R.string.edit)
        awaitText(R.string.password)
        replace(R.string.password, "zwei")
        tap(R.string.save)
        await { open.vault.entryTitled("Post").secret == "zwei" }
        tapIcon(R.string.menu)
        tap(R.string.history)
        tapIcon(R.string.show)
        awaitText("eins")
        tap(R.string.history_restore)
        await { open.vault.entryTitled("Post").secret == "eins" }
        assertEquals(listOf("eins", "zwei"), open.vault.entryTitled("Post").history.map { it.secret })
    }

    /** Looks at everything a screen reader could get. */
    @Test fun passwordIsHiddenUntilShown() {
        showOpen(sample())
        tap("Laden")
        awaitText("max")
        fun everything() = compose.onNode(isRoot()).printToString(Int.MAX_VALUE)
        assertFalse("geheim-laden" in everything())
        assertTrue(text(R.string.password_hidden) in everything())
        tapIcon(R.string.show)
        awaitText("geheim-laden")
        tapIcon(R.string.hide)
        await { "geheim-laden" !in everything() }
    }

    @Test fun copiesFields() {
        showOpen(sample())
        tap("Laden")
        tapIcon(R.string.copy_password)
        tapIcon(R.string.copy_user_name)
        await { copied.size == 2 }
        assertEquals(listOf("geheim-laden" to true, "max" to false), copied)
    }

    @Test fun onlyWebAddressesOpen() {
        showOpen(sample())
        tap("Laden")
        awaitText("javascript:alert(1)")
        assertFalse(hasIcon(R.string.open_address))
        tapIcon(R.string.back)
        tap("Geld")
        tap("Bank")
        await { hasIcon(R.string.open_address) }
    }

    @Test fun leavingChangedEditorAsks() {
        showOpen(sample())
        tap("Laden")
        tapIcon(R.string.edit)
        awaitText(R.string.edit_title)
        tapIcon(R.string.back)
        await { hasIcon(R.string.edit) }
        tapIcon(R.string.edit)
        awaitText(R.string.edit_title)
        replace(R.string.user_name, "moritz")
        tapIcon(R.string.back)
        awaitText(R.string.discard_title)
        tap(R.string.keep_editing)
        assertEquals("moritz", session.editor.value?.draft?.userName)
        tapIcon(R.string.back)
        tap(R.string.discard)
        await { session.editor.value == null }
        awaitText("max")
    }

    @Test fun rotationKeepsScreenAndDraft() {
        showOpen(sample())
        tap("Laden")
        tapIcon(R.string.edit)
        awaitText(R.string.edit_title)
        replace(R.string.user_name, "moritz")
        restoration.emulateSavedInstanceStateRestore()
        awaitText(R.string.edit_title)
        awaitText("moritz")
    }

    @Test fun lockClosesTheEditorAndSaysThatItSaved() {
        showOpen(sample())
        tap("Laden")
        tapIcon(R.string.edit)
        awaitText(R.string.edit_title)
        replace(R.string.user_name, "moritz")
        onMain { session.lock() }
        awaitText(R.string.unlock)
        onMain { session.unlock(TestVaults.PASSWORD) }
        awaitText(R.string.draft_saved)
        awaitText("moritz")
        assertFalse(isShown(R.string.edit_title))
    }

    @Test fun generatedPasswordLandsInEditor() {
        showOpen(sample())
        tap("Laden")
        tapIcon(R.string.edit)
        tapIcon(R.string.generator)
        tap(R.string.gen_use)
        awaitText(R.string.edit_title)
        val password = session.editor.value!!.draft.password
        assertEquals(20, password.length)
        assertTrue(password != "geheim-laden")
    }

    /** They decide where a password is filled in, so nobody may miss them. */
    @Test fun everyAddressIsShown() {
        val more = mapOf("KP2A_URL" to "https://konto.example", "KP2A_URL_1" to "https://drei.example")
        showOpen(TestVaults.empty().addImported(listOf(ImportedEntry(emptyList(), EntryDraft("Bank", "erika", "geheim", "https://bank.example", ""), more, emptySet(), emptyList())), now))
        awaitText("Bank")
        tap("Bank")
        for (address in more.values + "https://bank.example") awaitText(address)
        assertFalse(isShown(compose.activity.resources.getQuantityString(R.plurals.hidden_fields, 2, 2)))
    }

    @Test fun hiddenFieldsAreMentioned() {
        showOpen(TestVaults.bytes("keepassxc"))
        val entry = open.vault.allEntries().first { "otp" in it.fields.keys && !open.vault.isInRecycleBin(it.uuid) }
        onMain { services.navigator.open(Screen.Entry(entry.uuid)) }
        val fields = entry.fields.keys.count { it !in setOf("Title", "UserName", "Password", "URL", "Notes") }
        awaitText(compose.activity.resources.getQuantityString(R.plurals.hidden_fields, fields, fields))
    }

    /** In Arabic the signs at the end of a password would otherwise move to its beginning. Compares what is really drawn. */
    @Test fun passwordReadsTheSameInRightToLeftLanguages() {
        var direction by mutableStateOf(LayoutDirection.Ltr)
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ClearPassTheme { Column { PasswordRow("abc!"); TextRow("Adresse", "bank.example/") } }
            }
        }
        tapIcon(R.string.show)
        val texts = listOf("abc!", "bank.example/")
        fun drawn() = texts.map { compose.onNode(hasText(it)).captureToImage().toPixelMap().buffer.toList() }
        val expected = drawn()
        compose.runOnUiThread { direction = LayoutDirection.Rtl }
        compose.waitForIdle()
        for ((i, pixels) in drawn().withIndex()) assertEquals(texts[i], expected[i], pixels)
    }
}

class GeneratorTest : UiTest() {
    @Test fun lastKindOfCharacterStaysOn() {
        showOpen(TestVaults.empty())
        onMain { services.navigator.open(Screen.Generator) }
        awaitText(R.string.gen_upper)
        for (kind in listOf(R.string.gen_upper, R.string.gen_lower, R.string.gen_digits, R.string.gen_symbols, R.string.gen_symbols)) scrollAndTap(kind)
        tap(R.string.gen_copy)
        await { copied.isNotEmpty() }
        assertTrue(copied.single().first, copied.single().first.none { it.isLetterOrDigit() })
        assertTrue(copied.single().second)
        assertFalse(isShown(R.string.gen_use))
    }

    @Test fun makesWordsInBothLanguages() {
        showOpen(TestVaults.empty())
        onMain { services.navigator.open(Screen.Generator) }
        tap(R.string.gen_words)
        for (language in listOf(R.string.gen_german, R.string.gen_english)) {
            scrollAndTap(language)
            compose.waitForIdle()
            val before = copied.size
            tap(R.string.gen_copy)
            await { copied.size == before + 1 }
        }
        val lists = listOf(R.raw.words_de, R.raw.words_en).map { compose.activity.resources.openRawResource(it).bufferedReader().readLines().toSet() }
        for ((i, list) in lists.withIndex()) {
            val words = copied[i].first.split("-")
            assertTrue("${words.size}", words.size >= 6)
            assertTrue(words.all { it.isNotEmpty() })
            assertTrue(list.any { it in copied[i].first })
        }
    }
}
