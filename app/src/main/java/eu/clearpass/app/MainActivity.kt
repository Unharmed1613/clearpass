package eu.clearpass.app

import android.os.Bundle
import android.view.View
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.fragment.app.FragmentActivity
import eu.clearpass.app.ui.ClearPassUi
import eu.clearpass.app.ui.theme.ClearPassTheme

/** The only window. A FragmentActivity because the fingerprint prompt needs one. */
class MainActivity : FragmentActivity() {
    private val app get() = application as ClearPassApp

    override fun onCreate(savedInstanceState: Bundle?) {
        protectScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // No other password manager should offer to keep what is typed here.
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        setContent { ClearPassTheme { ClearPassUi(app.services) } }
    }

    override fun onStart() {
        // Before anything is drawn, because the time may have run out while the app was frozen.
        app.autoLock.onShown()
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        app.services.session.keepDraft()
        app.autoLock.onHidden()
    }

    override fun onUserInteraction() = app.autoLock.onTouched()
}
