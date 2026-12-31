package eu.clearpass.app.cloud

import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/** The service did not do what it was asked to; later it may. */
class CloudException(message: String) : IOException(message)

/** The service no longer lets the app in. Only signing in again helps. */
class SignInNeededException : IOException("Not signed in")

/** There is no room left at the service. */
class StorageFullException : IOException("No space left")

fun interface Access {
    /** A token to ask with; [refused] is one that the service has just turned down. */
    suspend fun token(refused: String?): String
}

class Tokens(val access: String, val refresh: String?, val expiresAt: Long)

/** Sign-in in the browser, for Koofr and Dropbox. */
class OAuth(
    private val config: CloudConfig,
    /** The package of the app, which is also the scheme that leads back to it. */
    private val scheme: String,
    private val transport: Transport,
    private val now: () -> Long,
) {
    fun begin(service: CloudService) = SignIn(service, randomText(), randomText(), now())

    fun pageFor(signIn: SignIn): String = when (signIn.service) {
        CloudService.KOOFR -> "https://app.koofr.net/oauth2/auth?" + formOf(
            "client_id" to config.koofrClientId,
            "response_type" to "code",
            "scope" to "mounts.read files.read files.edit",
            "redirect_uri" to redirect(signIn.service),
            "state" to signIn.state,
        )
        CloudService.DROPBOX -> "https://www.dropbox.com/oauth2/authorize?" + formOf(
            "client_id" to config.dropboxAppKey,
            "response_type" to "code",
            "token_access_type" to "offline",
            "redirect_uri" to redirect(signIn.service),
            "state" to signIn.state,
            "code_challenge" to challengeOf(signIn.verifier),
            "code_challenge_method" to "S256",
        )
        CloudService.GOOGLE_DRIVE -> error("Play services sign in to Google")
    }

    fun redirect(service: CloudService) = "$scheme://oauth/${service.name.lowercase()}"

    fun isFresh(signIn: SignIn) = now() - signIn.startedAt in 0..SIGN_IN_MILLIS

    fun exchange(signIn: SignIn, code: String): Tokens {
        val fields = arrayOf(
            "grant_type" to "authorization_code",
            "code" to code,
            "redirect_uri" to redirect(signIn.service),
        )
        val tokens = when (signIn.service) {
            CloudService.DROPBOX -> ask(signIn.service, *fields, "code_verifier" to signIn.verifier)
            else -> ask(signIn.service, *fields)
        }
        if (tokens.refresh == null) throw CloudException("No refresh token")
        return tokens
    }

    fun renew(service: CloudService, refreshToken: String): Tokens =
        ask(service, "grant_type" to "refresh_token", "refresh_token" to refreshToken)

    private fun ask(service: CloudService, vararg fields: Pair<String, String>): Tokens {
        val (url, own) = when (service) {
            CloudService.KOOFR -> "https://app.koofr.net/oauth2/token" to
                arrayOf("client_id" to config.koofrClientId, "client_secret" to config.koofrClientSecret)
            CloudService.DROPBOX -> "https://api.dropboxapi.com/oauth2/token" to
                arrayOf("client_id" to config.dropboxAppKey)
            CloudService.GOOGLE_DRIVE -> error("Play services sign in to Google")
        }
        val response = transport.send(
            HttpRequest(
                "POST", url, mapOf("Content-Type" to "application/x-www-form-urlencoded"),
                formOf(*fields, *own).toByteArray(),
            ),
        )
        if (response.status in 400..401 && jsonOf(response.text).text("error") == "invalid_grant") {
            throw SignInNeededException()
        }
        if (!response.ok) throw CloudException("Token: ${response.status}")
        val answer = jsonOf(response.text)
        val seconds = (answer?.get("expires_in") as? JsonPrimitive)?.longOrNull ?: 3600
        return Tokens(
            access = answer.text("access_token") ?: throw CloudException("No access token"),
            refresh = answer.text("refresh_token"),
            // A minute early, so that it does not run out on the way.
            expiresAt = now() + (seconds - 60).coerceAtLeast(0) * 1000,
        )
    }

    companion object {
        const val SIGN_IN_MILLIS = 10 * 60 * 1000L
    }
}

/** Tokens of [link], renewed when they run out. */
class OAuthAccess(
    private val link: CloudLink,
    private val store: LinkStore,
    private val oauth: OAuth,
    private val now: () -> Long,
) : Access {
    private val mutex = Mutex()

    override suspend fun token(refused: String?): String = mutex.withLock {
        val current = store.links.value.firstOrNull { it.id == link.id } ?: throw SignInNeededException()
        val usable = if (refused == null) now() < current.expiresAt else current.accessToken != refused
        if (usable) return current.accessToken
        val tokens = oauth.renew(link.service, current.refreshToken)
        store.update(link.id) {
            it.copy(
                accessToken = tokens.access,
                refreshToken = tokens.refresh ?: it.refreshToken,
                expiresAt = tokens.expiresAt,
            )
        }
        return tokens.access
    }
}

internal fun challengeOf(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
    .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))

private fun randomText(): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))

/** Null when it is not an object. */
internal fun jsonOf(text: String): JsonObject? = try {
    Json.parseToJsonElement(text) as? JsonObject
} catch (_: IllegalArgumentException) {
    null
}

internal fun JsonElement?.text(name: String): String? =
    ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull
