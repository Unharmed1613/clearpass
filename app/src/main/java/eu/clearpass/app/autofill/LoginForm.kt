package eu.clearpass.app.autofill

import android.text.InputType

/** One field on the screen of another app. [names] is everything that could tell what it is for, such as its id. */
data class FormField<out T>(
    val id: T, val hints: List<String> = emptyList(), val htmlType: String? = null, val names: String = "", val inputType: Int = 0,
    val webDomain: String? = null, val webScheme: String? = null, val focused: Boolean = false, val value: String = "",
) {
    /** Without [value], which must never show up in a log. */
    override fun toString() = "FormField($id, $hints, $htmlType, $inputType)"
}

/** The fields that belong together. [password] is the one to fill in, [newPasswords] are only read when saving. */
class LoginForm<out T>(
    val userName: FormField<T>?, val password: FormField<T>?, val newPasswords: List<FormField<T>>, val webDomain: String?, val webScheme: String?,
) {
    val fillable: List<FormField<T>> get() = listOfNotNull(userName, password)
}

/** [webDomain] and [webScheme] are only set if it was typed on a website. */
class Login(val userName: String, val password: String, val webDomain: String? = null, val webScheme: String? = null) {
    override fun toString() = "Login"
}

private enum class Kind { USER_NAME, PASSWORD, NEW_PASSWORD, TEXT, OTHER }

/** Null if this is not about logging in. All fields of the result belong to the same website. */
fun <T> findLogin(fields: List<FormField<T>>): LoginForm<T>? {
    val anchor = fields.firstOrNull { it.focused } ?: fields.firstOrNull { it.kind().isPassword } ?: fields.firstOrNull { it.kind() == Kind.USER_NAME } ?: return null
    // A page can show another page inside, which must not get anything of the outer one and the other way round.
    val own = fields.filter { it.webDomain == anchor.webDomain && it.webScheme == anchor.webScheme }.map { it to it.kind() }.filter { it.second != Kind.OTHER }

    val hinted = own.filter { (field, kind) -> kind == Kind.PASSWORD && field.isCurrentPassword() }
    val declaredNew = own.filter { it.second == Kind.NEW_PASSWORD }
    val firstPassword = own.indexOfFirst { it.second == Kind.PASSWORD }
    // Several in a row without any hint: for choosing a new password. With other fields in between it is another form.
    val row = if (firstPassword < 0) emptyList() else own.drop(firstPassword).takeWhile { it.second == Kind.PASSWORD }
    val password = hinted.firstOrNull() ?: row.singleOrNull()
    val newPasswords = if (declaredNew.isNotEmpty()) declaredNew else if (password == null) row else emptyList()

    val end = own.indexOf(password ?: newPasswords.firstOrNull())
    val before = if (end < 0) emptyList() else own.take(end).filter { it.second == Kind.TEXT }
    val userName = own.lastOrNull { it.second == Kind.USER_NAME && (end < 0 || own.indexOf(it) < end) } ?: own.firstOrNull { it.second == Kind.USER_NAME }
        ?: before.lastOrNull { (field, _) -> USER_WORDS.any { it in field.names.lowercase() } } ?: before.lastOrNull()
    if (userName == null && password == null && newPasswords.isEmpty()) return null
    return LoginForm(userName?.first, password?.first, newPasswords.map { it.first }, anchor.webDomain, anchor.webScheme)
}

/** What the user typed on one or several screens after each other. Null without a password. */
fun typedLogin(steps: List<List<FormField<*>>>): Login? {
    val forms = steps.mapNotNull { step -> findLogin(step.map { it.copy(focused = false) }) }
    val last = forms.lastOrNull { it.typedPassword() != null } ?: return null
    val userName = forms.take(forms.indexOf(last) + 1).asReversed()
        .filter { it.webDomain == last.webDomain }.firstNotNullOfOrNull { form -> form.userName?.value?.trim()?.takeIf { it.isNotEmpty() } }
    return Login(userName.orEmpty(), last.typedPassword().orEmpty(), last.webDomain, last.webScheme)
}

private fun LoginForm<*>.typedPassword(): String? = newPasswords.map { it.value }.lastOrNull { it.isNotEmpty() } ?: password?.value?.takeIf { it.isNotEmpty() }

private val Kind.isPassword get() = this == Kind.PASSWORD || this == Kind.NEW_PASSWORD

private val USER_WORDS = listOf("user", "login", "email", "e-mail", "benutzer", "account", "konto")
private val PASSWORD_WORDS = listOf("password", "passwd", "passwort", "kennwort")
private val NOT_A_LOGIN = listOf("cvc", "cvv", "card", "otp", "captcha", "search")
private val USER_HINTS = setOf("username", "newusername", "emailaddress")
private val PASSWORD_HINTS = setOf("password", "current-password")
private val NEW_PASSWORD_HINTS = setOf("newpassword", "new-password")
private val OTHER_HINTS = listOf("cc-", "creditcard", "one-time-code", "smsotp", "2faappotp", "emailotp")

private fun FormField<*>.allHints() = hints.flatMap { it.lowercase().split(' ') }

private fun FormField<*>.isCurrentPassword() = allHints().any { it in PASSWORD_HINTS }

private fun FormField<*>.kind(): Kind {
    val hints = allHints()
    val names = names.lowercase()
    return when {
        hints.any { hint -> OTHER_HINTS.any { hint.startsWith(it) } } -> Kind.OTHER
        hints.any { it in NEW_PASSWORD_HINTS } -> Kind.NEW_PASSWORD
        hints.any { it in PASSWORD_HINTS } -> Kind.PASSWORD
        hints.any { it in USER_HINTS } -> Kind.USER_NAME
        NOT_A_LOGIN.any { it in names } -> Kind.OTHER
        isPasswordField() || (mayShowPassword() && PASSWORD_WORDS.any { it in names }) -> Kind.PASSWORD
        isTextField() -> Kind.TEXT
        else -> Kind.OTHER
    }
}

private val inputClass get() = InputType.TYPE_MASK_CLASS
private fun FormField<*>.hasInput(kind: Int, variation: Int) = inputType and (inputClass or InputType.TYPE_MASK_VARIATION) == kind or variation

private fun FormField<*>.isPasswordField() = if (htmlType != null) htmlType.equals("password", ignoreCase = true) else
    hasInput(InputType.TYPE_CLASS_TEXT, InputType.TYPE_TEXT_VARIATION_PASSWORD) || hasInput(InputType.TYPE_CLASS_TEXT, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)

/** Apps use these types for other things, too, such as a PIN or a field without suggestions. */
private fun FormField<*>.mayShowPassword() = htmlType == null &&
    (hasInput(InputType.TYPE_CLASS_TEXT, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD) || hasInput(InputType.TYPE_CLASS_NUMBER, InputType.TYPE_NUMBER_VARIATION_PASSWORD))

private fun FormField<*>.isTextField() = if (htmlType != null) htmlType.lowercase() in setOf("text", "email", "tel") else
    inputType and inputClass in setOf(InputType.TYPE_CLASS_TEXT, InputType.TYPE_CLASS_NUMBER, InputType.TYPE_CLASS_PHONE) && !mayShowPassword()
