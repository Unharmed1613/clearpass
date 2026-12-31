package eu.clearpass.app.autofill

import android.text.InputType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

private const val TEXT = InputType.TYPE_CLASS_TEXT
private const val PASSWORD = TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
private const val VISIBLE = TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD

class LoginFormTest {
    private fun app(id: String, type: Int = TEXT, names: String = "", hint: String? = null, value: String = "", focused: Boolean = false) =
        FormField(id, listOfNotNull(hint), null, names, type, focused = focused, value = value)
    private fun web(id: String, type: String, hint: String? = null, domain: String = "bank.example", focused: Boolean = false, names: String = "") =
        FormField(id, listOfNotNull(hint), type, names, TEXT, domain, "https", focused)
    private fun <T> LoginForm<T>?.ids() = this?.let { listOf(it.userName?.id, it.password?.id) + it.newPasswords.map { f -> f.id } }

    @Test fun usesTheHintsOfTheApp() =
        assertEquals(listOf("u", "p"), findLogin(listOf(app("x"), app("u", hint = "username"), app("y"), app("p", PASSWORD, hint = "password"))).ids())

    @Test fun withoutHintsTheTextFieldBeforeThePasswordIsTheUserName() =
        assertEquals(listOf("u", "p"), findLogin(listOf(app("x"), app("u"), app("p", PASSWORD), app("z"))).ids())

    @Test fun aNameThatSaysUserNameWinsOverTheNearestField() =
        assertEquals(listOf("u", "p"), findLogin(listOf(app("u", names = "login_email"), app("server"), app("p", PASSWORD))).ids())

    @Test fun aPasswordAloneIsEnough() = assertEquals(listOf(null, "p"), findLogin(listOf(app("p", PASSWORD))).ids())

    @Test fun aUserNameAloneOnlyIfTheFieldSaysSo() {
        assertEquals(listOf("u", null), findLogin(listOf(web("u", "email", "username"))).ids())
        assertNull(findLogin(listOf(web("u", "email", "email"))))
        assertNull(findLogin(listOf(app("suche", names = "search"))))
    }

    @Test fun aShownPasswordCountsOnlyIfItsNameSaysSo() {
        assertEquals(listOf("u", "p"), findLogin(listOf(app("u"), app("p", VISIBLE, names = "password_input"))).ids())
        assertNull(findLogin(listOf(app("u"), app("p", VISIBLE, names = "coupon"))))
    }

    @Test fun cardNumbersAndCodesAreNoPasswords() {
        assertNull(findLogin(listOf(web("c", "password", "cc-csc"))))
        assertNull(findLogin(listOf(web("c", "password", "one-time-code"))))
        assertNull(findLogin(listOf(app("c", PASSWORD, names = "card_cvv"))))
    }

    @Test fun newPasswordsAreNotFilled() {
        assertEquals(listOf("u", null, "n"), findLogin(listOf(web("u", "text"), web("n", "password", "new-password"))).ids())
        assertEquals(listOf(null, null, "a", "b", "c"), findLogin(listOf(app("a", PASSWORD), app("b", PASSWORD), app("c", PASSWORD))).ids())
        assertEquals(listOf("u", null, "a", "b"), findLogin(listOf(app("u"), app("a", PASSWORD), app("b", PASSWORD))).ids())
    }

    @Test fun signingUpNextToLoggingInDoesNotDisturb() =
        assertEquals(listOf("u", "p"), findLogin(listOf(app("u"), app("p", PASSWORD), app("mail"), app("n", PASSWORD))).ids())

    /** A page can show another page inside. Only the fields of one of them belong together. */
    @Test fun fieldsOfDifferentSitesAreNeverMixed() {
        val fields = listOf(web("u", "text", domain = "evil.com"), web("p", "password", domain = "bank.example"))
        val form = findLogin(fields)
        assertEquals(listOf(null, "p"), form.ids())
        assertEquals("bank.example", form?.webDomain)
        val focusedElsewhere = listOf(web("a", "password", domain = "evil.com", focused = true), web("p", "password", domain = "bank.example"))
        assertEquals("evil.com", findLogin(focusedElsewhere)?.webDomain)
    }

    @Test fun readsWhatWasTyped() {
        val login = typedLogin(listOf(listOf(app("u", value = "me"), app("p", PASSWORD, value = "geheim"))))
        assertEquals("me" to "geheim", login?.let { it.userName to it.password })
    }

    @Test fun theUserNameCanComeFromTheStepBefore() {
        val login = typedLogin(listOf(listOf(web("u", "email", "username").copy(value = "me")), listOf(web("p", "password").copy(value = "geheim"))))
        assertEquals("me" to "geheim", login?.let { it.userName to it.password })
        val otherSite = typedLogin(listOf(listOf(web("u", "email", "username", "evil.com").copy(value = "me")), listOf(web("p", "password").copy(value = "geheim"))))
        assertEquals("", otherSite?.userName)
    }

    @Test fun theNewPasswordIsTheOneToKeep() {
        val login = typedLogin(listOf(listOf(app("a", PASSWORD, value = "alt"), app("b", PASSWORD, value = "neu"), app("c", PASSWORD, value = "neu"))))
        assertEquals("neu", login?.password)
        assertNull(typedLogin(listOf(listOf(app("p", PASSWORD)))))
    }

    @Test fun nothingTypedShowsUpInALog() {
        val field = app("p", PASSWORD, value = "geheim")
        assertFalse("geheim" in field.toString())
        assertFalse("geheim" in Login("me", "geheim").toString())
    }
}
