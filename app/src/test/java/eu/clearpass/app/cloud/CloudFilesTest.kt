package eu.clearpass.app.cloud

import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The requests as the services document them, against answers written down here. */
class CloudFilesTest {
    private val requests = mutableListOf<HttpRequest>()
    private val answers = mutableListOf<HttpResponse>()
    private val transport = Transport { request ->
        requests += request
        answers.removeAt(0)
    }
    private val refused = mutableListOf<String?>()
    private val access = Access { old -> refused += old; if (old == null) "first" else "second" }

    /** No text: every byte has to arrive as it is. */
    private val content = ByteArray(256) { it.toByte() }
    private val md5 = "e2c865db4162bed963bfaa9ef6ac18f0"

    private fun files(service: CloudService) = cloudFiles(service, access, transport)

    private fun answer(status: Int, text: String = "{}") {
        answers += HttpResponse(status, text.toByteArray())
    }

    private fun HttpRequest.query(): Map<String, String> = URI(url).rawQuery.split("&").associate {
        val (name, value) = it.split("=")
        name to URLDecoder.decode(value, "UTF-8")
    }

    private fun HttpRequest.path() = url.substringBefore('?')
    private fun HttpRequest.latin() = String(body!!, Charsets.ISO_8859_1)
    private fun ByteArray.latin() = String(this, Charsets.ISO_8859_1)

    private val places = """{"places":[{"id":"other","isPrimary":false},{"id":"m-1","isPrimary":true}]}"""

    @Test fun koofrMakesTheFolderForTheFirstFile() = runBlocking {
        answer(200, places)
        answer(404)
        answer(200)
        answer(200, """{"name":"a.kdbx","size":256,"hash":"$md5"}""")
        files(CloudService.KOOFR).write("a.kdbx", content)
        assertEquals(
            listOf(
                "https://app.koofr.net/api/v2.1/places",
                "https://app.koofr.net/content/api/v2.1/mounts/m-1/files/put",
                "https://app.koofr.net/api/v2.1/mounts/m-1/files/folder",
                "https://app.koofr.net/content/api/v2.1/mounts/m-1/files/put",
            ),
            requests.map { it.path() },
        )
        assertEquals("""{"name":"clearpass"}""", requests[2].latin())
        val put = requests[3]
        assertEquals(mapOf("path" to "/clearpass", "filename" to "a.kdbx", "autorename" to "false", "overwrite" to "true", "info" to "true"), put.query())
        val boundary = put.headers.getValue("Content-Type").substringAfter("boundary=")
        assertTrue(put.latin().startsWith("--$boundary\r\n"))
        assertTrue(put.latin().contains("\r\n\r\n${content.latin()}\r\n--$boundary--"))
        assertEquals("Bearer first", put.headers["Authorization"])
    }

    @Test fun koofrListsReadsAndDeletes() = runBlocking {
        val koofr = files(CloudService.KOOFR)
        answer(200, places)
        answer(200, """{"files":[{"name":"a.kdbx","type":"file"},{"name":"sub","type":"dir"}]}""")
        val file = koofr.list().single()
        assertEquals(CloudFile("/clearpass/a.kdbx", "a.kdbx"), file)
        answers += HttpResponse(200, content)
        assertArrayEquals(content, koofr.read(file))
        assertEquals("/clearpass/a.kdbx", requests.last().query()["path"])
        answer(404)
        koofr.delete(file)
        assertEquals("DELETE", requests.last().method)
        // Nothing has been saved yet.
        answer(404)
        assertEquals(emptyList<CloudFile>(), koofr.list())
    }

    @Test fun dropboxFollowsEveryPage() = runBlocking {
        answer(200, """{"entries":[{".tag":"file","name":"a"}],"cursor":"c1","has_more":true}""")
        answer(200, """{"entries":[{".tag":"folder","name":"x"},{".tag":"file","name":"b"}],"cursor":"c2","has_more":false}""")
        assertEquals(listOf("a", "b"), files(CloudService.DROPBOX).list().map { it.name })
        assertEquals("""{"cursor":"c1"}""", requests[1].latin())
    }

    @Test fun dropboxWritesReadsAndDeletes() = runBlocking {
        val dropbox = files(CloudService.DROPBOX)
        answer(200, """{"name":"a","size":256,"content_hash":"${content.dropboxHash()}"}""")
        dropbox.write("a", content)
        assertEquals("https://content.dropboxapi.com/2/files/upload", requests[0].url)
        assertEquals("""{"path":"/a","mode":"overwrite","mute":true}""", requests[0].headers["Dropbox-API-Arg"])
        assertArrayEquals(content, requests[0].body)
        answers += HttpResponse(200, content)
        assertArrayEquals(content, dropbox.read(CloudFile("/a", "a")))
        answer(409, """{"error_summary":"path_lookup/not_found/.."}""")
        dropbox.delete(CloudFile("/a", "a"))
        answer(409, """{"error_summary":"path_write/no_write_permission/.."}""")
        fails { dropbox.delete(CloudFile("/a", "a")) }
    }

    @Test fun drivePutsANewFileInItsFolder() = runBlocking {
        answer(200, """{"files":[]}""")
        answer(200, """{"files":[]}""")
        answer(200, """{"id":"f"}""")
        answer(200, """{"id":"1","size":"256","md5Checksum":"$md5"}""")
        files(CloudService.GOOGLE_DRIVE).write("a", content)
        assertTrue(requests[2].latin().contains("application/vnd.google-apps.folder"))
        assertEquals("https://www.googleapis.com/upload/drive/v3/files", requests[3].path())
        assertTrue(requests[3].latin().contains(""""parents":["f"]"""))
        assertTrue(requests[3].latin().contains("\r\n\r\n${content.latin()}\r\n--"))
    }

    @Test fun driveReplacesAFileOfTheSameName() = runBlocking {
        answer(200, """{"files":[{"id":"1","name":"b"}],"nextPageToken":"p2"}""")
        answer(200, """{"files":[{"id":"2","name":"a"}]}""")
        answer(200, """{"id":"2","size":"256","md5Checksum":"$md5"}""")
        files(CloudService.GOOGLE_DRIVE).write("a", content)
        assertEquals("p2", requests[1].query()["pageToken"])
        assertEquals("PATCH", requests[2].method)
        assertEquals("https://www.googleapis.com/upload/drive/v3/files/2", requests[2].path())
        assertArrayEquals(content, requests[2].body)
    }

    @Test fun onlyWhatArrivedCompletelyCounts() {
        fun drive(stored: String) {
            answers.clear()
            answer(200, """{"files":[{"id":"2","name":"a"}]}""")
            answer(200, stored)
            fails { files(CloudService.GOOGLE_DRIVE).write("a", content) }
        }
        drive("""{"id":"2","size":"255","md5Checksum":"$md5"}""")
        drive("""{"id":"2","size":"256","md5Checksum":"00"}""")
        drive("{}")
        answers.clear()
        answer(200, """{"size":256,"content_hash":"00"}""")
        fails { files(CloudService.DROPBOX).write("a", content) }
        answers.clear()
        answer(200, places)
        answer(200, """{"size":256,"hash":"00"}""")
        fails { files(CloudService.KOOFR).write("a", content) }
    }

    @Test fun aFullStorageIsTold() {
        for ((status, text) in listOf(507 to "", 413 to "", 409 to """{"error_summary":"path/insufficient_space/.."}""", 403 to """{"error":{"errors":[{"reason":"storageQuotaExceeded"}]}}""")) {
            answers.clear()
            answer(status, text)
            assertThrows(StorageFullException::class.java) { runBlocking { files(CloudService.DROPBOX).write("a", content) } }
        }
    }

    @Test fun aRefusedTokenIsRenewedOnce() = runBlocking {
        answer(401)
        answer(200, "text")
        assertEquals("text", files(CloudService.DROPBOX).read(CloudFile("/a", "a")).decodeToString())
        assertEquals(listOf(null, "first"), refused)
        assertEquals("Bearer second", requests[1].headers["Authorization"])
        answer(401)
        answer(401)
        assertThrows(SignInNeededException::class.java) { runBlocking { files(CloudService.DROPBOX).read(CloudFile("/a", "a")) } }
        Unit
    }

    @Test fun anErrorIsNeverTakenForAFile() {
        for (service in CloudService.entries) {
            answers.clear()
            if (service == CloudService.KOOFR) answer(200, places)
            answer(500, "broken")
            fails { files(service).read(CloudFile("/a", "a")) }
            answers.clear()
            repeat(3) { answer(500) }
            fails { files(service).list() }
        }
    }

    /** Checked against a second implementation: 4 MB blocks, the last one shorter. */
    @Test fun dropboxHashGoesByBlocks() {
        val sha = java.security.MessageDigest.getInstance("SHA-256")
        val big = ByteArray(4 * 1024 * 1024 + 5) { (it % 251).toByte() }
        val blocks = sha.digest(big.copyOfRange(0, 4 * 1024 * 1024)) + sha.digest(big.copyOfRange(4 * 1024 * 1024, big.size))
        assertEquals(sha.digest(blocks).hex(), big.dropboxHash())
    }

    private fun fails(block: suspend () -> Unit) {
        assertThrows(IOException::class.java) { runBlocking { block() } }
    }
}
