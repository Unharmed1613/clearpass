package eu.clearpass.app.ui.generator

import android.content.Context
import eu.clearpass.app.R

/** The words for passphrases, one per line. Sources: docs/third-party.md. */
object WordLists {
    fun load(context: Context, language: String): List<String> =
        context.resources.openRawResource(if (language == "de") R.raw.words_de else R.raw.words_en).bufferedReader().useLines { lines -> lines.filter { it.isNotBlank() }.toList() }
}
