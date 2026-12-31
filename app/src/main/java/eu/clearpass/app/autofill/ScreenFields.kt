package eu.clearpass.app.autofill

import android.app.assist.AssistStructure
import android.app.assist.AssistStructure.ViewNode
import android.os.Build
import android.view.View
import android.view.autofill.AutofillId

/** All fields for text on the screen of another app, from the top down. What they are for is decided in [findLogin]. */
fun AssistStructure.fields(): List<FormField<AutofillId>> = buildList {
    fun visit(node: ViewNode, parentDomain: String?, parentScheme: String?) {
        val domain = node.webDomain?.takeIf { it.isNotEmpty() }
        val scheme = if (domain == null) parentScheme else if (Build.VERSION.SDK_INT >= 28) node.webScheme else null
        val site = domain ?: parentDomain
        node.toField(site, scheme)?.let(::add)
        for (i in 0 until node.childCount) visit(node.getChildAt(i), site, scheme)
    }
    for (i in 0 until windowNodeCount) visit(getWindowNodeAt(i).rootViewNode, null, null)
}

private fun ViewNode.toField(domain: String?, scheme: String?): FormField<AutofillId>? {
    val id = autofillId ?: return null
    if (autofillType != View.AUTOFILL_TYPE_TEXT || visibility != View.VISIBLE || !isEnabled) return null
    val html = htmlInfo?.takeIf { it.tag.equals("input", ignoreCase = true) }?.attributes.orEmpty().associate { it.first.orEmpty().lowercase() to it.second.orEmpty() }
    return FormField(
        id, autofillHints.orEmpty().filterNotNull() + listOfNotNull(html["autocomplete"]), html["type"],
        listOfNotNull(idEntry, hint, html["name"], html["id"], html["label"]).joinToString(" "), inputType, domain, scheme, isFocused,
        autofillValue?.takeIf { it.isText }?.textValue?.toString() ?: text?.toString().orEmpty(),
    )
}
