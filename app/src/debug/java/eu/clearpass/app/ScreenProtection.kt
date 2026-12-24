package eu.clearpass.app

import android.app.Activity
import android.view.WindowManager

/** Like the release version, but can be switched off for test screenshots: `am start … --ez screenshots true`. */
fun Activity.protectScreen() {
    if (!intent.getBooleanExtra("screenshots", false)) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
}
