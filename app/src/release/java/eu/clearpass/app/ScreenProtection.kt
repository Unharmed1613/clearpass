package eu.clearpass.app

import android.app.Activity
import android.view.WindowManager

/** No screenshots, no recording, and nothing to see in the list of recent apps. */
fun Activity.protectScreen() = window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
