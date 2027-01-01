package eu.clearpass.app.autofill

import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.Group
import eu.clearpass.app.vault.Vault

/** Who gets what is filled in. */
sealed interface FillTarget {
    /** For the list of those that are never filled in. */
    val key: String

    /** A page in a known browser. [secure]: opened with https. */
    data class Web(val host: String, val secure: Boolean) : FillTarget {
        override val key get() = WEB_KEY + host
    }

    data class App(val packageName: String, val signatures: Set<String>) : FillTarget {
        override val key get() = APP_KEY + packageName
    }

    companion object {
        const val WEB_KEY = "web:"
        const val APP_KEY = "app:"
    }
}

/** Whether an entry may be filled in, and what the user has to be asked before. */
enum class Check {
    FITS,

    /** The right address, but anyone in the same network could read along. */
    INSECURE,

    /** Linked, but without a signature: the app could be a fake one. */
    CONFIRM_APP,

    /** Not linked with this app yet. */
    LINK_APP,

    /** For another address or none. */
    OTHER_SITE,

    /** Linked with an app of the same name, but from someone else. Never filled in. */
    OTHER_SIGNATURE,
}

/**
 * Null if there is nobody to fill in for. The address counts only from a known browser: every other app could claim any.
 * [signatures] are the certificates Android has checked, empty if they could not be read.
 */
fun targetOf(packageName: String, signatures: Set<String>, webDomain: String?, webScheme: String?): FillTarget? = when {
    signatures.isEmpty() -> null
    isKnownBrowser(packageName, signatures) -> webDomain?.let(::hostOf)?.let { FillTarget.Web(it, webScheme.equals("https", ignoreCase = true)) }
    else -> FillTarget.App(packageName, signatures)
}

fun Entry.check(target: FillTarget): Check = when (target) {
    is FillTarget.Web -> {
        if (hosts().none { hostMatches(it, target.host) }) Check.OTHER_SITE else if (target.secure) Check.FITS else Check.INSECURE
    }
    is FillTarget.App -> {
        val links = appLinks().filter { it.packageName == target.packageName }
        when {
            links.isEmpty() -> Check.LINK_APP
            links.any { link -> link.signatures.any { it in target.signatures } } -> Check.FITS
            links.all { it.signatures.isEmpty() } -> Check.CONFIRM_APP
            else -> Check.OTHER_SIGNATURE
        }
    }
}

/** The entries for [target] outside the recycle bin, the closest address first. */
fun Vault.matches(target: FillTarget): List<Entry> {
    val found = mutableListOf<Entry>()
    fun visit(folder: Group) {
        if (folder.uuid == recycleBinId) return
        folder.entries.filterTo(found) { it.check(target) in setOf(Check.FITS, Check.INSECURE, Check.CONFIRM_APP) }
        folder.groups.forEach(::visit)
    }
    visit(root)
    val byTitle = compareBy<Entry> { it.fields.title?.content.orEmpty().lowercase() }
    if (target !is FillTarget.Web) return found.sortedWith(byTitle)
    return found.sortedWith(compareByDescending<Entry> { entry -> entry.hosts().filter { hostMatches(it, target.host) }.maxOf { it.length } }.then(byTitle))
}

// More addresses of an entry, named as in KeePassXC and Keepass2Android.
private const val ADDRESS = "KP2A_URL"
private val ADDRESS_FIELD = Regex("$ADDRESS(_\\d+)?")

fun isAddressField(name: String): Boolean = ADDRESS_FIELD.matches(name)

internal fun addressField(index: Int): String = if (index == 0) ADDRESS else "${ADDRESS}_$index"

/** Besides the one every entry has. */
fun Entry.moreAddresses(): List<String> = fields.filterKeys(::isAddressField).values.map { it.content }.filter { it.isNotBlank() }

/** Of every address it holds. */
internal fun Entry.hosts(): List<String> = (listOf(fields.url?.content.orEmpty()) + moreAddresses()).mapNotNull(::hostOf)
