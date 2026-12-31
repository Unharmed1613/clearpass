package eu.clearpass.app.cloud

import java.io.IOException
import java.net.URI
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Enough of Dropbox to keep files in, without a network. */
class FakeDropbox : Transport {
    val files = sortedMapOf<String, ByteArray>()
    var offline = false
    var signedOut = false
    var full = false

    /** Loses the end of every upload. */
    var cutsOff = false
    var uploads = 0

    override fun send(request: HttpRequest): HttpResponse {
        if (offline) throw IOException("No network")
        fun answer(text: String, status: Int = 200) = HttpResponse(status, text.toByteArray())
        val path = URI(request.url).path
        if (signedOut) return answer("""{"error":"invalid_grant"}""", if (path == "/oauth2/token") 400 else 401)
        val argument = jsonOf(request.headers["Dropbox-API-Arg"] ?: request.body?.decodeToString().orEmpty())
        val name = argument.text("path").orEmpty().removePrefix("/")
        return when (path) {
            "/oauth2/token" -> answer("""{"access_token":"a","refresh_token":"r","expires_in":14400}""")
            "/2/files/upload" -> {
                if (full) return answer("""{"error_summary":"path/insufficient_space/."}""", 409)
                uploads++
                val stored = request.body!!.let { if (cutsOff) it.copyOf(it.size - 1) else it }
                files[name] = stored
                answer("""{"size":${stored.size},"content_hash":"${stored.dropboxHash()}"}""")
            }
            "/2/files/download" -> files[name]?.let { HttpResponse(200, it) } ?: answer("{}", 409)
            "/2/files/delete_v2" -> answer("{}").also { files.remove(name) }
            "/2/files/list_folder" -> answer(
                buildJsonObject {
                    putJsonArray("entries") { for (file in files.keys) addJsonObject { put(".tag", "file"); put("name", file) } }
                    put("has_more", false)
                }.toString(),
            )
            else -> answer("{}", 404)
        }
    }
}

/** Google with one account, whose files lie in [drive]. */
class FakeGoogle : GoogleAccess {
    var signedOut = false
    override fun available() = true
    override suspend fun authorize() = GoogleGrant.Granted("g")
    override fun grantFrom(answer: android.content.Intent?): GoogleGrant? = null
    override fun forAccount(account: String) = Access { if (signedOut) throw SignInNeededException() else "g" }
    override fun accountOf(token: String, transport: Transport) = "ich@example.org"
}

/** Readable, unlike the keystore, but not the same as the text. */
object FakeSealer : Sealer {
    override fun seal(text: String) = ByteArray(text.toByteArray().size) { (text.toByteArray()[it] + 1).toByte() }
    override fun open(bytes: ByteArray) = ByteArray(bytes.size) { (bytes[it] - 1).toByte() }.decodeToString()
}
