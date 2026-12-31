package eu.clearpass.fillprobe

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** A login like in many apps, without any hints for autofill. Signing in only shows what was filled in. Use made-up passwords. */
class ProbeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        login()
    }

    private fun login() {
        val userName = EditText(this).apply { hint = "User name"; inputType = InputType.TYPE_CLASS_TEXT }
        val password = EditText(this).apply { hint = "Password"; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD }
        val button = Button(this).apply { text = "Sign in" }
        button.setOnClickListener { signedIn("${userName.text} / ${password.text}") }
        show(userName, password, button)
    }

    private fun signedIn(text: String) = show(TextView(this).apply { this.text = "Signed in: $text" }, Button(this).apply { this.text = "Again"; setOnClickListener { login() } })

    private fun show(vararg views: android.view.View) = setContentView(
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 300, 48, 48)
            views.forEach(::addView)
        },
    )
}
