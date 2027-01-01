package eu.clearpass.app.ui

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import eu.clearpass.app.R
import eu.clearpass.app.TestVaults
import eu.clearpass.app.ui.components.PasswordField
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.addEntry
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every app the user lets help with the screen gets to see what is asked for here (ADR 0004). */
class HiddenPasswordTest : UiTest() {
    private fun toldToHelpers(field: SemanticsMatcher = hasSetTextAction()): AccessibilityNodeInfo {
        val id = compose.onNode(field).fetchSemanticsNode().id
        return compose.runOnUiThread {
            fun find(view: View): View? = if (view.accessibilityNodeProvider != null) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }
            find(compose.activity.window.decorView)!!.accessibilityNodeProvider.createAccessibilityNodeInfo(id)!!
        }
    }

    @Test fun masterPasswordIsToldOnlyWhileItIsShown() {
        show { PasswordField(remember { TextFieldState() }, "Feld", {}) }
        compose.onNode(hasSetTextAction()).performTextInput(TestVaults.PASSWORD)
        val hidden = toldToHelpers()
        assertTrue(hidden.isPassword)
        assertFalse(hidden.text.toString().contains(TestVaults.PASSWORD))
        assertFalse(hidden.toString().contains(TestVaults.PASSWORD))
        tapIcon(R.string.show)
        compose.waitForIdle()
        assertTrue(toldToHelpers().text.toString().contains(TestVaults.PASSWORD))
        tapIcon(R.string.hide)
        compose.waitForIdle()
        assertEquals("•".repeat(TestVaults.PASSWORD.length), toldToHelpers().text.toString())
    }

    @Test fun passwordOfAnEntryIsToldOnlyWhileItIsShown() {
        val (vault, id) = TestVaults.empty().let { it.addEntry(it.root.uuid, EntryDraft("Titel", "ich", "nur-ein-Test-1", "", ""), Instant.EPOCH) }
        showOpen(vault)
        onMain { services.navigator.open(Screen.Entry(id)) }
        tapIcon(R.string.edit)
        val field = hasSetTextAction() and hasText(text(R.string.password))
        awaitText(R.string.edit_title)
        assertFalse(toldToHelpers(field).text.toString().contains("nur-ein"))
        tapIcon(R.string.show)
        compose.waitForIdle()
        assertTrue(toldToHelpers(field).text.toString().contains("nur-ein-Test-1"))
    }
}
