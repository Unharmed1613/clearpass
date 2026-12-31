package eu.clearpass.app.autofill

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.slice.Slice
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.graphics.BlendMode
import android.graphics.drawable.Icon
import android.os.Build
import android.service.autofill.Dataset
import android.service.autofill.InlinePresentation
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.RemoteViews
import android.widget.inline.InlinePresentationSpec
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import eu.clearpass.app.MainActivity
import eu.clearpass.app.R

/** The fields to fill in, as far as they are on the screen. */
class FillIds(val userName: AutofillId?, val password: AutofillId?) {
    val all: List<AutofillId> get() = listOfNotNull(userName, password)
}

/** Room for suggestions in the keyboard. Null before Android 11 or if the keyboard cannot do it. Then Android shows a popup. */
class InlineRoom private constructor(private val specs: List<InlinePresentationSpec>, val count: Int) {
    fun spec(index: Int): InlinePresentationSpec? = if (index >= count) null else specs.getOrNull(index) ?: specs.lastOrNull()

    companion object {
        @RequiresApi(30)
        fun of(request: InlineSuggestionsRequest?): InlineRoom? =
            request?.takeIf { it.maxSuggestionCount > 0 }?.let { InlineRoom(it.inlinePresentationSpecs, it.maxSuggestionCount) }
    }
}

/** Fills in [login] at once. */
fun Context.loginDataset(ids: FillIds, login: Login, title: String, spec: InlinePresentationSpec? = null): Dataset {
    val values = listOfNotNull(ids.userName?.let { it to login.userName }, ids.password?.let { it to login.password }).filter { it.second.isNotEmpty() }
    return dataset(values.map { it.first to AutofillValue.forText(it.second) }, title, login.userName, spec, null)
}

/** Opens clearpass first. Holds nothing of the vault but what is shown. */
fun Context.askingDataset(ids: FillIds, title: String, detail: String, spec: InlinePresentationSpec?, open: IntentSender): Dataset =
    dataset(ids.all.map { it to null }, title, detail, spec, open)

// The newer way with Presentations exists only from Android 13 on and does nothing more.
@Suppress("DEPRECATION")
private fun Context.dataset(
    values: List<Pair<AutofillId, AutofillValue?>>, title: String, detail: String, spec: InlinePresentationSpec?, open: IntentSender?,
): Dataset {
    val views = RemoteViews(packageName, R.layout.autofill_suggestion).apply {
        setTextViewText(R.id.suggestion_title, title)
        setTextViewText(R.id.suggestion_detail, detail)
        if (detail.isEmpty()) setViewVisibility(R.id.suggestion_detail, android.view.View.GONE)
    }
    return Dataset.Builder(views).apply {
        for ((id, value) in values) setValue(id, value)
        if (Build.VERSION.SDK_INT >= 30 && spec != null) inline(title, detail, spec)?.let { setInlinePresentation(it) }
        if (open != null) setAuthentication(open)
    }.build()
}

@SuppressLint("RestrictedApi") // Slice is what the library hands to Android.
@RequiresApi(30)
private fun Context.inline(title: String, detail: String, spec: InlinePresentationSpec): InlinePresentation? {
    if (UiVersions.INLINE_UI_VERSION_1 !in UiVersions.getVersions(spec.style)) return null
    // Where a long press leads.
    val about = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val content = InlineSuggestionUi.newContentBuilder(about).setTitle(title).setContentDescription(listOf(title, detail).filter { it.isNotEmpty() }.joinToString(", "))
        .setStartIcon(Icon.createWithResource(this, R.drawable.ic_lock).setTintBlendMode(BlendMode.DST_IN))
    if (detail.isNotEmpty()) content.setSubtitle(detail)
    val slice: Slice = content.build().slice
    return InlinePresentation(slice, spec, false)
}
