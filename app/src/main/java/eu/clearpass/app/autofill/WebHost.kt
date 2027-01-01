package eu.clearpass.app.autofill

import eu.clearpass.app.ui.vault.webAddress
import java.net.IDN

private val HOST = Regex("""[a-z0-9_-]+(\.[a-z0-9_-]+)*""")
private const val AMBIGUOUS = "ßẞς\u200C\u200D"
private val NUMERIC = Regex("""[0-9.]+""")

/** The host of a web address without `www.`, null if it is anything else. */
fun hostOf(address: String): String? {
    val full = webAddress(address) ?: return null
    val authority = full.substringAfter("://").takeWhile { it !in "/?#" }
    // Browsers read a backslash as a slash, so what comes after it is not the host.
    if ('\\' in authority) return null
    val name = authority.substringAfterLast('@').replace(Regex(""":\d*$"""), "").removeSuffix(".")
    // Java reads these by an old rule, as another site than today's browsers.
    if (name.any { it in AMBIGUOUS }) return null
    val host = try {
        IDN.toASCII(name).lowercase()
    } catch (_: IllegalArgumentException) {
        return null
    }
    return host.removePrefix("www.").takeIf { HOST.matches(it) }
}

/** Whether a page at [page] may get what an entry for [entry] holds: the same host or below it. Both come from [hostOf]. */
fun hostMatches(entry: String, page: String): Boolean =
    entry == page || ('.' in entry && !NUMERIC.matches(page) && page.endsWith(".$entry") && entry !in PublicSuffixes)
