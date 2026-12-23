package eu.clearpass.app.vault

import app.keemobile.kotpass.cryptography.EncryptedValue
import app.keemobile.kotpass.database.Credentials
import app.keemobile.kotpass.database.KeePassDatabase
import app.keemobile.kotpass.database.decode
import app.keemobile.kotpass.database.encode
import app.keemobile.kotpass.database.header.KdfParameters
import app.keemobile.kotpass.models.CustomDataValue
import app.keemobile.kotpass.models.DatabaseContent
import app.keemobile.kotpass.models.Entry
import app.keemobile.kotpass.models.FormatVersion
import app.keemobile.kotpass.models.Group
import app.keemobile.kotpass.models.Meta
import app.keemobile.kotpass.models.TimeData
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.temporal.ChronoUnit

sealed interface OpenError {
    /** The file format does not tell these two apart reliably. A missing key file looks the same, too. */
    object WrongPasswordOrDamaged : OpenError
    object NotAVault : OpenError
    object UnsupportedVersion : OpenError
}

/** Has no cause on purpose: the text of the original error can contain vault data. */
class VaultException(val error: OpenError) : Exception(error.javaClass.simpleName)

/** Turns vault files into [Vault]s and back. */
object VaultCodec {
    private const val GENERATOR = "clearpass"
    private const val MIN_FILE_SIZE = 12
    private const val SIGNATURE = 0x9AA2D903.toInt()
    private const val SIGNATURE_KDBX = 0xB54BFB67.toInt()

    fun credentials(masterPassword: String): Credentials = Credentials.from(EncryptedValue.fromString(masterPassword))

    fun create(name: String, credentials: Credentials, kdf: KdfParameters.Argon2): Vault {
        // KDBX stores whole seconds.
        val now = Instant.now().truncatedTo(ChronoUnit.SECONDS)
        val meta = Meta(
            generator = GENERATOR, name = name.xmlSafe(), settingsChanged = now, nameChanged = now, descriptionChanged = now,
            defaultUserChanged = now, masterKeyChanged = now, recycleBinEnabled = true, recycleBinChanged = now,
        )
        val db = KeePassDatabase.Ver4x.create(name.xmlSafe(), meta, credentials)
        return Vault(
            db.copy(
                header = db.header.copy(kdfParameters = kdf),
                content = db.content.copy(group = db.content.group.copy(times = TimeData.create(now))),
            ),
        )
    }

    /** Slow on purpose, like every unlock. */
    fun decode(bytes: ByteArray, credentials: Credentials): Vault {
        // kotpass reads the whole header before it looks at the signature, so check that first.
        if (bytes.size < MIN_FILE_SIZE || intAt(bytes, 0) != SIGNATURE) throw VaultException(OpenError.NotAVault)
        val major = intAt(bytes, 8) ushr 16
        if (intAt(bytes, 4) != SIGNATURE_KDBX || major !in 3..4) throw VaultException(OpenError.UnsupportedVersion)

        val parser = VaultXmlParser()
        val db = try {
            KeePassDatabase.decode(bytes.inputStream(), credentials, contentParser = parser)
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null // A damaged header can ask for any amount of memory.
        } ?: throw VaultException(OpenError.WrongPasswordOrDamaged)
        return Vault(db, parser.found)
    }

    /** As slow as unlocking, because the key is derived anew each time. */
    fun encode(vault: Vault): ByteArray = ByteArrayOutputStream().also { out ->
        val db = vault.db
        val needsNewerVersion = db is KeePassDatabase.Ver4x && !db.header.version.isAtLeast(4, 1) && db.content.hasVersion41Data()
        (if (needsNewerVersion) db.copy(header = db.header.copy(version = FormatVersion(4, 1))) else db).encode(out)
    }.toByteArray()

    private fun intAt(bytes: ByteArray, offset: Int): Int =
        (3 downTo 0).fold(0) { acc, i -> (acc shl 8) or (bytes[offset + i].toInt() and 0xFF) }
}

/** kotpass leaves these out of a 4.0 file without a word. */
private fun DatabaseContent.hasVersion41Data(): Boolean =
    meta.customData.hasTimes() || meta.customIcons.values.any { it.name != null || it.lastModified != null } || group.hasVersion41Data()

private fun Group.hasVersion41Data(): Boolean =
    previousParentGroup != null || tags.isNotEmpty() || customData.hasTimes() ||
        entries.any { entry -> entry.hasVersion41Data() || entry.history.any { it.hasVersion41Data() } } ||
        groups.any { it.hasVersion41Data() }

private fun Entry.hasVersion41Data(): Boolean = previousParentGroup != null || !qualityCheck || customData.hasTimes()

private fun Map<String, CustomDataValue>.hasTimes(): Boolean = values.any { it.lastModified != null }

/** Without characters that XML cannot hold. A single one of them would make the whole vault unreadable. */
internal fun String.xmlSafe(): String {
    var i = 0
    val out = StringBuilder(length)
    while (i < length) {
        val c = codePointAt(i)
        if (c == 0x9 || c == 0xA || c == 0xD || c in 0x20..0xD7FF || c in 0xE000..0xFFFD || c >= 0x10000) out.appendCodePoint(c)
        i += Character.charCount(c)
    }
    return if (out.length == length) this else out.toString()
}
