package eu.clearpass.app.cloud

import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** [key] is what the service finds the file by. */
data class CloudFile(val key: String, val name: String)

/** The folder of the app at one service. Everything throws [java.io.IOException] when it fails. */
interface CloudFiles {
    suspend fun list(): List<CloudFile>
    suspend fun read(file: CloudFile): ByteArray

    /** Returns only if the service confirms that the file is there completely. */
    suspend fun write(name: String, bytes: ByteArray)

    /** A file that is gone already is fine. */
    suspend fun delete(file: CloudFile)
}

fun cloudFiles(service: CloudService, access: Access, transport: Transport): CloudFiles {
    val calls = Calls(access, transport)
    return when (service) {
        CloudService.KOOFR -> KoofrFiles(calls)
        CloudService.GOOGLE_DRIVE -> DriveFiles(calls)
        CloudService.DROPBOX -> DropboxFiles(calls)
    }
}

class Calls(private val access: Access, private val transport: Transport) {
    /** Any answer but "not signed in". A refused token is renewed once. */
    suspend fun ask(method: String, url: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null): HttpResponse =
        withContext(Dispatchers.IO) {
            val token = access.token(null)
            val first = send(token, method, url, headers, body)
            if (first.status != 401) return@withContext first
            val second = send(access.token(token), method, url, headers, body)
            if (second.status == 401) throw SignInNeededException()
            second
        }

    private fun send(token: String, method: String, url: String, headers: Map<String, String>, body: ByteArray?) =
        transport.send(HttpRequest(method, url, headers + ("Authorization" to "Bearer $token"), body))
}

private val FULL = Regex("quota|insufficient_space|not_?enough_?space", RegexOption.IGNORE_CASE)

private fun HttpResponse.orFail(): HttpResponse = when {
    ok -> this
    status == 413 || status == 507 || (status in listOf(400, 403, 409) && FULL.containsMatchIn(text)) -> throw StorageFullException()
    else -> throw CloudException("Status $status")
}

/** The services answer an upload with what they stored. [hash] is left out where the answer has none. */
private fun HttpResponse.confirm(size: Int, hashName: String, hash: String) {
    val stored = jsonOf(orFail().text)
    if (stored.text("size")?.toLongOrNull() != size.toLong()) throw CloudException("Not completely stored")
    val theirs = stored.text(hashName) ?: return
    if (theirs.isNotEmpty() && !theirs.equals(hash, ignoreCase = true)) throw CloudException("Stored with errors")
}

private fun ByteArray.md5() = MessageDigest.getInstance("MD5").digest(this).hex()

/** As Dropbox defines it: the hash of the hashes of all blocks of 4 MB. */
internal fun ByteArray.dropboxHash(): String {
    val whole = MessageDigest.getInstance("SHA-256")
    for (start in indices step BLOCK) whole.update(MessageDigest.getInstance("SHA-256").apply { update(this@dropboxHash, start, minOf(BLOCK, size - start)) }.digest())
    return whole.digest().hex()
}

private const val BLOCK = 4 * 1024 * 1024

internal fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

private val JSON = mapOf("Content-Type" to "application/json")
private const val BINARY = "application/octet-stream"

private fun JsonElement?.items(name: String): List<JsonObject> = ((this as? JsonObject)?.get(name) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()

private fun JsonElement?.isTrue(name: String) = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.booleanOrNull == true

/** In a visible folder at the top, as Koofr has none for apps. */
private class KoofrFiles(private val calls: Calls) : CloudFiles {
    private var mount: String? = null

    /** The user's own storage, not a connected one. */
    private suspend fun mount(): String = mount ?: run {
        val places = jsonOf(calls.ask("GET", "$API/places").orFail().text).items("places")
        val id = places.firstOrNull { it.isTrue("isPrimary") }.text("id")
        encoded(id ?: throw CloudException("No storage")).also { mount = it }
    }

    private suspend fun files(operation: String) = "$API/mounts/${mount()}/files/$operation"
    private suspend fun content(operation: String) = "$CONTENT/mounts/${mount()}/files/$operation"

    override suspend fun list(): List<CloudFile> {
        val answer = calls.ask("GET", files("list") + "?" + formOf("path" to FOLDER))
        if (answer.status == 404) return emptyList()
        return jsonOf(answer.orFail().text).items("files").filter { it.text("type") != "dir" }.mapNotNull { it.text("name") }.map { CloudFile("$FOLDER/$it", it) }
    }

    override suspend fun read(file: CloudFile): ByteArray =
        calls.ask("GET", content("get/${encoded(file.name)}") + "?" + formOf("path" to file.key)).orFail().body

    override suspend fun write(name: String, bytes: ByteArray) {
        val url = content("put") + "?" + formOf("path" to FOLDER, "filename" to name, "autorename" to "false", "overwrite" to "true", "info" to "true")
        val boundary = "clearpass-${UUID.randomUUID()}"
        val headers = mapOf("Content-Type" to "multipart/form-data; boundary=$boundary")
        val body = "--$boundary\r\nContent-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\nContent-Type: $BINARY\r\n\r\n".toByteArray() +
            bytes + "\r\n--$boundary--\r\n".toByteArray()
        var answer = calls.ask("POST", url, headers, body)
        if (answer.status == 404) {
            // The first file: the folder is missing.
            val folder = buildJsonObject { put("name", FOLDER.removePrefix("/")) }.toString().toByteArray()
            val made = calls.ask("POST", files("folder") + "?" + formOf("path" to "/"), JSON, folder)
            if (made.status != 409) made.orFail()
            answer = calls.ask("POST", url, headers, body)
        }
        answer.confirm(bytes.size, "hash", bytes.md5())
    }

    override suspend fun delete(file: CloudFile) {
        val answer = calls.ask("DELETE", files("remove") + "?" + formOf("path" to file.key))
        if (answer.status != 404) answer.orFail()
    }

    private companion object {
        const val API = "https://app.koofr.net/api/v2.1"
        const val CONTENT = "https://app.koofr.net/content/api/v2.1"
        const val FOLDER = "/clearpass"
    }
}

/** In the folder Dropbox gives the app, Apps/clearpass. The app sees nothing else. */
private class DropboxFiles(private val calls: Calls) : CloudFiles {
    override suspend fun list(): List<CloudFile> {
        val found = mutableListOf<CloudFile>()
        var answer = jsonOf(calls.ask("POST", "$API/files/list_folder", JSON, """{"path":""}""".toByteArray()).orFail().text)
        while (true) {
            answer.items("entries").filter { it.text(".tag") == "file" }.mapNotNullTo(found) { entry -> entry.text("name")?.let { CloudFile("/$it", it) } }
            if (!answer.isTrue("has_more")) return found
            val cursor = buildJsonObject { put("cursor", answer.text("cursor")) }.toString().toByteArray()
            answer = jsonOf(calls.ask("POST", "$API/files/list_folder/continue", JSON, cursor).orFail().text)
        }
    }

    override suspend fun read(file: CloudFile): ByteArray {
        val argument = buildJsonObject { put("path", file.key) }.toString()
        return calls.ask("POST", "$CONTENT/files/download", mapOf("Dropbox-API-Arg" to argument)).orFail().body
    }

    override suspend fun write(name: String, bytes: ByteArray) {
        val argument = buildJsonObject {
            put("path", "/$name")
            put("mode", "overwrite")
            put("mute", true)
        }.toString()
        calls.ask("POST", "$CONTENT/files/upload", mapOf("Dropbox-API-Arg" to argument, "Content-Type" to BINARY), bytes)
            .confirm(bytes.size, "content_hash", bytes.dropboxHash())
    }

    override suspend fun delete(file: CloudFile) {
        val argument = buildJsonObject { put("path", file.key) }.toString().toByteArray()
        val answer = calls.ask("POST", "$API/files/delete_v2", JSON, argument)
        val gone = answer.status == 409 && jsonOf(answer.text).text("error_summary").orEmpty().startsWith("path_lookup/not_found")
        if (!gone) answer.orFail()
    }

    private companion object {
        const val API = "https://api.dropboxapi.com/2"
        const val CONTENT = "https://content.dropboxapi.com/2"
    }
}

/** In a visible folder. With the scope `drive.file` the app sees only what it made itself. */
private class DriveFiles(private val calls: Calls) : CloudFiles {
    private suspend fun search(query: String): List<JsonObject> {
        val found = mutableListOf<JsonObject>()
        var page: String? = null
        do {
            val fields = formOf("q" to query, "pageSize" to "1000", "orderBy" to "createdTime", "fields" to "nextPageToken,files(id,name)")
            val answer = jsonOf(calls.ask("GET", "$API/files?$fields" + page?.let { "&" + formOf("pageToken" to it) }.orEmpty()).orFail().text)
            found += answer.items("files")
            page = answer.text("nextPageToken")
        } while (page != null)
        return found
    }

    /** The user may have renamed the folder or moved things, so files are looked up without it. */
    override suspend fun list(): List<CloudFile> = search("mimeType != '$FOLDER_TYPE' and trashed = false")
        .mapNotNull { file -> file.text("id")?.let { id -> file.text("name")?.let { CloudFile(id, it) } } }

    private suspend fun folder(): String {
        search("mimeType = '$FOLDER_TYPE' and name = 'clearpass' and trashed = false").firstNotNullOfOrNull { it.text("id") }?.let { return it }
        val about = buildJsonObject {
            put("name", "clearpass")
            put("mimeType", FOLDER_TYPE)
        }.toString().toByteArray()
        return jsonOf(calls.ask("POST", "$API/files?fields=id", JSON, about).orFail().text).text("id") ?: throw CloudException("No folder")
    }

    override suspend fun read(file: CloudFile): ByteArray = calls.ask("GET", "$API/files/${encoded(file.key)}?alt=media").orFail().body

    override suspend fun write(name: String, bytes: ByteArray) {
        // Drive allows many files of one name. One from an attempt whose answer got lost is replaced.
        val existing = list().firstOrNull { it.name == name }
        val answer = if (existing != null) {
            calls.ask("PATCH", "$UPLOAD/${encoded(existing.key)}?uploadType=media&$STORED", mapOf("Content-Type" to BINARY), bytes)
        } else {
            val folder = folder()
            val about = buildJsonObject {
                put("name", name)
                put("mimeType", BINARY)
                putJsonArray("parents") { add(folder) }
            }
            val boundary = "clearpass-${UUID.randomUUID()}"
            val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$about\r\n--$boundary\r\nContent-Type: $BINARY\r\n\r\n".toByteArray() +
                bytes + "\r\n--$boundary--".toByteArray()
            calls.ask("POST", "$UPLOAD?uploadType=multipart&$STORED", mapOf("Content-Type" to "multipart/related; boundary=$boundary"), body)
        }
        answer.confirm(bytes.size, "md5Checksum", bytes.md5())
    }

    override suspend fun delete(file: CloudFile) {
        val answer = calls.ask("DELETE", "$API/files/${encoded(file.key)}")
        if (answer.status != 404) answer.orFail()
    }

    private companion object {
        const val API = "https://www.googleapis.com/drive/v3"
        const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
        const val STORED = "fields=id,size,md5Checksum"
        const val FOLDER_TYPE = "application/vnd.google-apps.folder"
    }
}
