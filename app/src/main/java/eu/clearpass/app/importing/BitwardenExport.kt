package eu.clearpass.app.importing

import eu.clearpass.app.autofill.hostOf
import eu.clearpass.app.vault.EntryDraft
import eu.clearpass.app.vault.xmlSafe
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val APP = "androidapp://"
private const val STEAM = "steam://"
private const val HIDDEN = "1"

// How Bitwarden compares an address. These two are none that clearpass may fill in.
private const val MATCH_PATTERN = "4"
private const val MATCH_NEVER = "5"

internal fun readBitwarden(text: String): ExportFile {
    val file = try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (_: IllegalArgumentException) {
        null // The message would quote the file.
    } ?: return ExportFile.Unknown
    if (file.text("encrypted") == "true") return ExportFile.Encrypted
    val items = file["items"] as? JsonArray ?: return ExportFile.Unknown
    val folders = file.list("folders").associate { it.text("id") to it.text("name").orEmpty().split('/').map { name -> name.xmlSafe().trim() }.filter { name -> name.isNotEmpty() } }
    return ExportFile.Readable(ExportSource.BITWARDEN, items.filterIsInstance<JsonObject>().filter { it.text("deletedDate") == null }.map { it.toEntry(folders[it.text("folderId")].orEmpty()) })
}

private fun JsonObject.toEntry(folder: List<String>): ImportedEntry {
    val fields = FieldCollector()
    val login = part("login")
    val userName = login?.text("username").orEmpty()
    val addresses = login?.list("uris").orEmpty().mapNotNull { uri -> uri.text("uri")?.trim()?.takeIf { it.isNotEmpty() }?.let { it to uri.text("match") } }
    val (apps, pages) = addresses.partition { it.first.startsWith(APP) }
    val (usable, others) = pages.partition { (address, match) -> match != MATCH_PATTERN && match != MATCH_NEVER && hostOf(address) != null }
    val url = usable.firstOrNull()?.first.orEmpty()
    val title = text("name")?.trim().orEmpty().ifEmpty { hostOf(url).orEmpty() }

    apps.forEach { fields.app(it.first.removePrefix(APP).trim('/')) }
    usable.drop(1).forEach { fields.address(it.first) }
    others.forEach { fields.given("Address", it.first, false) }
    login?.text("totp")?.let { fields.own("otp", otpAddress(it.trim(), title, userName), protect = true) }
    login?.list("fido2Credentials")?.forEach { fields.given("Passkey", it.toString(), true) }
    part("card")?.let { card ->
        fields.own("Cardholder name", card.text("cardholderName"))
        fields.own("Brand", card.text("brand"))
        fields.own("Number", card.text("number"), protect = true)
        fields.own("Expiration", listOfNotNull(card.text("expMonth")?.padStart(2, '0'), card.text("expYear")).joinToString("/"))
        fields.own("Security code", card.text("code"), protect = true)
    }
    part("identity")?.let { person -> for ((key, name) in IDENTITY) fields.own(name, person.text(key), protect = key in IDENTITY_SECRET) }
    part("sshKey")?.let { key ->
        fields.own("Private key", key.text("privateKey"), protect = true)
        fields.own("Public key", key.text("publicKey"))
        fields.own("Fingerprint", key.text("keyFingerprint"))
    }
    list("fields").forEach { fields.given(it.text("name").orEmpty(), it.text("value"), it.text("type") == HIDDEN) }

    val old = list("passwordHistory").mapNotNull { entry -> entry.text("password")?.takeIf { it.isNotEmpty() }?.let { OldPassword(time(entry.text("lastUsedDate")), it) } }
    return ImportedEntry(folder, EntryDraft(title, userName, login?.text("password").orEmpty(), url, text("notes").orEmpty()), fields.values, fields.secret, old.sortedBy { it.until })
}

/** Bitwarden also takes the bare key. Other KeePass programs expect an address. */
private fun otpAddress(totp: String, title: String, userName: String): String? {
    if (totp.isEmpty() || totp.startsWith("otpauth://", ignoreCase = true)) return totp
    val steam = totp.startsWith(STEAM, ignoreCase = true)
    val key = (if (steam) totp.drop(STEAM.length) else totp).filterNot { it.isWhitespace() || it == '-' }.uppercase()
    val label = listOf(title, userName).filter { it.isNotEmpty() }.joinToString(":") { encode(it) }
    val issuer = if (steam) "Steam" else title
    return "otpauth://totp/$label?secret=${encode(key)}&issuer=${encode(issuer)}&period=30" + if (steam) "&digits=5&encoder=steam" else "&digits=6"
}

private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

private fun time(text: String?): Instant = try {
    text?.let { OffsetDateTime.parse(it).toInstant() } ?: Instant.EPOCH
} catch (_: DateTimeException) {
    Instant.EPOCH
}

private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
private fun JsonObject.part(name: String): JsonObject? = this[name] as? JsonObject
private fun JsonObject.list(name: String): List<JsonObject> = (this[name] as? JsonArray).orEmpty<JsonElement>().filterIsInstance<JsonObject>()

private val IDENTITY = listOf(
    "title" to "Title of address", "firstName" to "First name", "middleName" to "Middle name", "lastName" to "Last name", "username" to "Username",
    "company" to "Company", "email" to "Email", "phone" to "Phone", "address1" to "Address 1", "address2" to "Address 2", "address3" to "Address 3",
    "postalCode" to "Postal code", "city" to "City", "state" to "State", "country" to "Country",
    "ssn" to "Social security number", "passportNumber" to "Passport number", "licenseNumber" to "License number",
)
private val IDENTITY_SECRET = setOf("ssn", "passportNumber", "licenseNumber")
