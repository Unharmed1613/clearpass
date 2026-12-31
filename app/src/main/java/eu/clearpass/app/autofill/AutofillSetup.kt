package eu.clearpass.app.autofill

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.autofill.AutofillManager

/** Whether Chrome lets other password managers fill in. */
enum class ChromeState { MISSING, TOO_OLD, OFF, ON }

/** What the user has to switch on outside clearpass. */
interface AutofillSetup {
    /** False on devices without autofill, such as some with little memory. */
    val supported: Boolean

    /** clearpass is chosen in Android's settings. */
    val active: Boolean
    val chrome: ChromeState
    fun appName(packageName: String): String
}

class AndroidAutofillSetup(private val context: Context) : AutofillSetup {
    private val manager get() = context.getSystemService(AutofillManager::class.java)
    override val supported get() = manager?.isAutofillSupported == true
    override val active get() = manager?.hasEnabledAutofillServices() == true

    // As described in https://developer.android.com/identity/autofill/autofill-services
    override val chrome: ChromeState
        get() {
            if (context.packageManager.getLaunchIntentForPackage(CHROME) == null) return ChromeState.MISSING
            return try {
                context.contentResolver.query(Uri.parse("content://$CHROME.AutofillThirdPartyModeContentProvider/autofill_third_party_mode"), arrayOf(COLUMN), null, null, null)
                    ?.use { if (it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(COLUMN)) == 1) ChromeState.ON else ChromeState.OFF } ?: ChromeState.TOO_OLD
            } catch (_: RuntimeException) {
                ChromeState.TOO_OLD // Another app can fail in any way.
            }
        }

    override fun appName(packageName: String) = context.packageManager.appName(packageName)

    companion object {
        const val CHROME = "com.android.chrome"
        private const val COLUMN = "autofill_third_party_state"

        fun chooseService(context: Context) = Intent(Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE, Uri.parse("package:${context.packageName}"))
        fun chromeSettings() = Intent(Intent.ACTION_APPLICATION_PREFERENCES).setPackage(CHROME)
            .addCategory(Intent.CATEGORY_DEFAULT).addCategory(Intent.CATEGORY_APP_BROWSER).addCategory(Intent.CATEGORY_PREFERENCE)
    }
}
