package eu.clearpass.app.autofill

import app.keemobile.kotpass.models.Entry
import eu.clearpass.app.vault.Vault
import eu.clearpass.app.vault.changeFields
import java.time.Instant
import java.util.UUID

// The same fields as in KeePassDX, so that a link counts in both apps: "AndroidApp", "AndroidApp Signature", then "AndroidApp_1" and so on.
private const val APP = "AndroidApp"
private const val SIGNATURE = "AndroidApp Signature"
private const val BETWEEN = "##SIG##"
private val APP_FIELD = Regex("$APP(_\\d+)?")
private val LINK_FIELD = Regex("($APP|$SIGNATURE)(_\\d+)?")

/** An app that may get what an entry holds. No [signatures]: made in another program that does not store them. */
data class AppLink(val packageName: String, val signatures: Set<String>)

fun isLinkField(name: String): Boolean = LINK_FIELD.matches(name)

fun Entry.appLinks(): List<AppLink> = linkSuffixes().map { suffix -> AppLink(text(APP + suffix), signatures(suffix)) }

/** The fields of a first link, for a new entry. */
internal fun AppLink.toFields(suffix: String = ""): Map<String, String> =
    mapOf(APP + suffix to packageName, SIGNATURE + suffix to signatures.joinToString(BETWEEN)).filterValues { it.isNotEmpty() }

/** Adds the signature to a link that has none. Never replaces one: whoever wants that has to remove the link first. */
fun Vault.linkApp(entryId: UUID, app: AppLink, now: Instant): Vault {
    val entry = requireNotNull(entry(entryId)) { "No such entry" }
    val same = entry.linkSuffixes().filter { entry.text(APP + it) == app.packageName }
    if (same.any { suffix -> entry.signatures(suffix).any { it in app.signatures } }) return this
    require(same.all { entry.signatures(it).isEmpty() }) { "Linked with another signature" }
    val suffix = same.firstOrNull()
        ?: generateSequence(0) { it + 1 }.map { if (it == 0) "" else "_$it" }.first { APP + it !in entry.fields && SIGNATURE + it !in entry.fields }
    return changeFields(entryId, emptySet(), app.toFields(suffix), now)
}

fun Vault.unlinkApp(entryId: UUID, packageName: String, now: Instant): Vault {
    val entry = requireNotNull(entry(entryId)) { "No such entry" }
    val gone = entry.linkSuffixes().filter { entry.text(APP + it) == packageName }.flatMap { listOf(APP + it, SIGNATURE + it) }.toSet()
    return changeFields(entryId, gone, emptyMap(), now)
}

private fun Entry.linkSuffixes(): List<String> =
    fields.keys.filter { APP_FIELD.matches(it) && text(it).isNotEmpty() }.map { it.removePrefix(APP) }.sortedBy { it.drop(1).toIntOrNull() ?: 0 }

private fun Entry.text(field: String): String = fields[field]?.content.orEmpty().trim()

private fun Entry.signatures(suffix: String): Set<String> =
    text(SIGNATURE + suffix).split(BETWEEN).map { it.trim().uppercase() }.filter { it.isNotEmpty() }.toSet()
