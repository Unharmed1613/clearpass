package eu.clearpass.app.importing

import eu.clearpass.app.autofill.hostOf
import eu.clearpass.app.vault.EntryDraft

private const val ANDROID = "android://"

/** Chrome and Firefox. They are told apart by the names in the first line. */
internal fun readBrowser(text: String): ExportFile {
    val lines = parseCsv(text)
    val names = lines.firstOrNull()?.map { it.trim().lowercase() } ?: return ExportFile.Unknown
    val source = when {
        !names.containsAll(listOf("url", "username", "password")) -> return ExportFile.Unknown
        "name" in names -> ExportSource.CHROME
        "httprealm" in names -> ExportSource.FIREFOX
        else -> return ExportFile.Unknown
    }
    val items = lines.drop(1).mapNotNull { line ->
        fun column(name: String) = line.getOrNull(names.indexOf(name)).orEmpty()
        entry(column("name"), column("url").trim(), column("username"), column("password"), column("note"))
    }
    return ExportFile.Readable(source, items)
}

private fun entry(name: String, url: String, userName: String, password: String, note: String): ImportedEntry? {
    // Firefox keeps the key of its own account in there.
    if (url.startsWith("chrome://") || listOf(url, userName, password, note).all { it.isBlank() }) return null
    val fields = FieldCollector()
    // In front of the @ is the signature, but in a form that Android does not use.
    val app = if (url.startsWith(ANDROID)) url.substringAfterLast('@').trim('/').also(fields::app) else null
    val title = name.trim().ifEmpty { app ?: hostOf(url) ?: url }
    return ImportedEntry(emptyList(), EntryDraft(title, userName, password, if (app == null) url else "", note), fields.values, fields.secret)
}

/** Text in quotes may contain commas, line breaks and doubled quotes. Empty lines are left out. */
internal fun parseCsv(text: String): List<List<String>> {
    val lines = mutableListOf<List<String>>()
    var line = mutableListOf<String>()
    val field = StringBuilder()
    var quoted = false
    fun endField() {
        line += field.toString()
        field.clear()
    }
    fun endLine() {
        endField()
        if (line.size > 1 || line.single().isNotEmpty()) lines += line
        line = mutableListOf()
    }
    var i = 0
    while (i < text.length) {
        val c = text[i]
        when {
            quoted && c == '"' && text.getOrNull(i + 1) == '"' -> { field.append('"'); i++ }
            quoted -> if (c == '"') quoted = false else field.append(c)
            c == '"' && field.isEmpty() -> quoted = true
            c == ',' -> endField()
            c == '\n' -> endLine()
            c == '\r' && text.getOrNull(i + 1) == '\n' -> Unit
            else -> field.append(c)
        }
        i++
    }
    endLine()
    return lines
}
