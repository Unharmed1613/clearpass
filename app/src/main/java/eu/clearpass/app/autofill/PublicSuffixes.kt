package eu.clearpass.app.autofill

/** Addresses below which anyone can get a page, like `co.uk` or `github.io`. The list is in the app, nothing is fetched. */
object PublicSuffixes {
    private val rules: Set<String> by lazy {
        val file = requireNotNull(javaClass.getResourceAsStream("/eu/clearpass/app/autofill/public_suffixes.txt")) { "List is missing" }
        file.bufferedReader().useLines { lines -> lines.filterTo(HashSet()) { it.isNotEmpty() && !it.startsWith("//") } }
    }

    /** [host] comes from [hostOf]. */
    operator fun contains(host: String): Boolean = when {
        "!$host" in rules -> false
        host in rules -> true
        else -> '.' in host && "*." + host.substringAfter('.') in rules
    }
}
