package eu.clearpass.app.clipboard

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle

/** Copies from the vault and empties the clipboard after a while, also when the app is no longer in front. */
class SecretClipboard(private val context: Context) {
    private val manager = context.getSystemService(ClipboardManager::class.java)

    /** [sensitive] hides the text in the preview that Android shows. */
    fun copy(text: String, sensitive: Boolean, clearAfterSeconds: Int) {
        manager.setPrimaryClip(clipOf(text, sensitive))
        ClipboardClearService.start(context, clearAfterSeconds)
    }

    internal fun clipOf(text: String, sensitive: Boolean): ClipData = ClipData.newPlainText("", text).apply {
        val key = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else "android.content.extra.IS_SENSITIVE"
        if (sensitive) description.extras = PersistableBundle().apply { putBoolean(key, true) }
    }

    /** Clears whatever is there: in the background Android does not tell whether it is still ours. */
    fun clear() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) manager.clearPrimaryClip() else manager.setPrimaryClip(ClipData.newPlainText("", ""))
    }
}
