package eu.clearpass.app.cloud

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

enum class CloudProblem { NO_ANSWER, STORAGE_FULL, SIGN_IN_AGAIN }

/** The connection to one service, and what became of the last backup. */
data class CloudLink(
    val service: CloudService,
    /** Tells this connection from a later one, which work begun for this one must not touch. */
    val id: String = UUID.randomUUID().toString(),
    /** Only for Google, whose tokens stay with Play services. */
    val account: String? = null,
    val accessToken: String = "",
    val refreshToken: String = "",
    val expiresAt: Long = 0,
    /** Epoch milliseconds of the last successful backup. */
    val savedAt: Long? = null,
    /** Of what was saved then. */
    val savedHash: String? = null,
    val problem: CloudProblem? = null,
) {
    /** Without the tokens, so that they cannot end up in a message. */
    override fun toString() = "CloudLink($service, $id, $problem)"
}

/** A sign-in that is under way in the browser. */
class SignIn(val service: CloudService, val state: String, val verifier: String, val startedAt: Long)

private data class Stored(val links: List<CloudLink> = emptyList(), val signIn: SignIn? = null)

/** Turns text into bytes for the disk and back; null for bytes it cannot read. */
interface Sealer {
    /** Throws [IOException] if the keystore fails. */
    fun seal(text: String): ByteArray
    fun open(bytes: ByteArray): String?
}

/**
 * Keeps the connections in [file], at most one for each service. The file lies outside of Android's backup:
 * a second phone must not get the tokens of the first. Writing throws [IOException] and then changes nothing.
 */
class LinkStore(private val file: File, private val sealer: Sealer) {
    private var stored = load()
    private val current = MutableStateFlow(stored.links)

    val links: StateFlow<List<CloudLink>> = current.asStateFlow()

    /** Changes the link with [id]; does nothing when it has been cut or replaced since. */
    @Synchronized
    fun update(id: String, change: (CloudLink) -> CloudLink) {
        if (stored.links.none { it.id == id }) return
        save(stored.copy(links = stored.links.map { if (it.id == id) change(it) else it }))
    }

    @Synchronized
    fun connect(link: CloudLink) = save(stored.copy(links = (stored.links.filter { it.service != link.service } + link).sortedBy { it.service }))

    @Synchronized
    fun disconnect(service: CloudService) = save(stored.copy(links = stored.links.filter { it.service != service }))

    @Synchronized
    fun begin(signIn: SignIn) = save(stored.copy(signIn = signIn))

    /** The sign-in that waits for its answer; each one counts for one answer only. */
    @Synchronized
    fun takeSignIn(state: String): SignIn? {
        val signIn = stored.signIn?.takeIf { it.state == state } ?: return null
        save(stored.copy(signIn = null))
        return signIn
    }

    private fun load(): Stored = try {
        (if (file.exists()) sealer.open(file.readBytes()) else null)?.let(::jsonOf)?.toStored() ?: Stored()
    } catch (_: IOException) {
        Stored()
    }

    private fun save(value: Stored) {
        val temp = File(file.path + ".tmp")
        FileOutputStream(temp).use {
            it.write(sealer.seal(value.toJson().toString()))
            it.fd.sync()
        }
        Files.move(temp.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        stored = value
        current.value = value.links
    }
}

private fun Stored.toJson() = buildJsonObject {
    putJsonArray("links") {
        for (link in links) addJsonObject {
            put("service", link.service.name)
            put("id", link.id)
            put("account", link.account)
            put("access", link.accessToken)
            put("refresh", link.refreshToken)
            put("expires", link.expiresAt)
            put("savedAt", link.savedAt)
            put("savedHash", link.savedHash)
            put("problem", link.problem?.name)
        }
    }
    if (signIn != null) putJsonObject("signIn") {
        put("service", signIn.service.name)
        put("state", signIn.state)
        put("verifier", signIn.verifier)
        put("startedAt", signIn.startedAt)
    }
}

private fun JsonElement?.service() = CloudService.entries.firstOrNull { it.name == text("service") }

private fun JsonObject.toStored() = Stored(
    links = (this["links"] as? JsonArray).orEmpty().mapNotNull { link ->
        CloudLink(
            link.service() ?: return@mapNotNull null, link.text("id") ?: return@mapNotNull null, link.text("account"),
            link.text("access").orEmpty(), link.text("refresh").orEmpty(), link.text("expires")?.toLongOrNull() ?: 0,
            link.text("savedAt")?.toLongOrNull(), link.text("savedHash"), CloudProblem.entries.firstOrNull { it.name == link.text("problem") },
        )
    },
    signIn = this["signIn"]?.let { waiting ->
        SignIn(waiting.service() ?: return@let null, waiting.text("state") ?: return@let null, waiting.text("verifier").orEmpty(), waiting.text("startedAt")?.toLongOrNull() ?: 0)
    },
)

/** With a key that never leaves the keystore of the device. */
object KeystoreSealer : Sealer {
    private const val KEY = "cloud-links"
    private const val STORE = "AndroidKeyStore"
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12

    override fun seal(text: String): ByteArray = try {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key() ?: newKey())
        cipher.iv + cipher.doFinal(text.toByteArray())
    } catch (e: GeneralSecurityException) {
        throw IOException("Keystore", e)
    } catch (e: ProviderException) {
        throw IOException("Keystore", e) // Some devices report keystore trouble this way.
    }

    override fun open(bytes: ByteArray): String? = try {
        val key = key()
        if (key == null || bytes.size <= IV_BYTES) null else {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: ProviderException) {
        null
    }

    private fun key(): SecretKey? = KeyStore.getInstance(STORE).apply { load(null) }.getKey(KEY, null) as SecretKey?

    private fun newKey(): SecretKey = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).run {
        init(
            KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        generateKey()
    }
}
