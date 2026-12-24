package eu.clearpass.app

import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import eu.clearpass.app.store.SafVaultFile
import java.io.IOException
import java.security.MessageDigest
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Shows how a cloud app treats files: writes random bytes, never a vault, and reads them back at once, after 5 and after 30 seconds. */
class CloudProbeActivity : ComponentActivity() {
    private val log = mutableStateListOf<String>()
    private var picked by mutableStateOf<Uri?>(null)
    private val files by lazy { PersistedFiles(contentResolver) }
    private val create = registerForActivityResult(CreateDocument("application/octet-stream"), ::use)
    private val open = registerForActivityResult(OpenDocument(), ::use)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Still allowed after a restart?
        picked = contentResolver.persistedUriPermissions.firstOrNull { PROBE in it.uri.toString() }?.uri
        setContent {
            Column(Modifier.safeDrawingPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
                Button({ create.launch("$PROBE.bin") }) { Text("Create") }
                Button({ open.launch(arrayOf("*/*")) }) { Text("Open") }
                Button({ write(100_000) }, enabled = picked != null) { Text("Write 100 KB") }
                Button({ write(1_000) }, enabled = picked != null) { Text("Write 1 KB") }
                Button({ lifecycleScope.launch { read("read") } }, enabled = picked != null) { Text("Read") }
                Text(picked?.authority ?: "No file")
                for (line in log.asReversed()) Text(line, fontFamily = FontFamily.Monospace)
            }
        }
    }

    private fun use(uri: Uri?) {
        if (uri == null) return
        lifecycleScope.launch {
            log += if (files.vault(uri) != null) "picked, may write" else "picked, read only"
            picked = uri
        }
    }

    private fun write(size: Int) {
        lifecycleScope.launch {
            val bytes = Random.nextBytes(size)
            val file = SafVaultFile(contentResolver, picked ?: return@launch)
            timed("write ${describe(bytes)}", file) { file.write(bytes); "" }
            read("at once", bytes)
            delay(5_000)
            read("after 5 s", bytes)
            delay(25_000)
            read("after 30 s", bytes)
        }
    }

    private suspend fun read(label: String, expected: ByteArray? = null) {
        val file = SafVaultFile(contentResolver, picked ?: return)
        timed(label, file) {
            val bytes = file.read()
            describe(bytes) + if (expected == null) "" else if (bytes.contentEquals(expected)) " same" else " DIFFERENT"
        }
    }

    private suspend fun timed(label: String, file: SafVaultFile, block: suspend () -> String) {
        val start = SystemClock.elapsedRealtime()
        val result = try {
            block()
        } catch (e: IOException) {
            "${e.message}, access lost: ${file.accessLost}"
        }
        log += "$label: $result (${SystemClock.elapsedRealtime() - start} ms)"
    }

    private fun describe(bytes: ByteArray) =
        "${bytes.size} B " + MessageDigest.getInstance("SHA-256").digest(bytes).take(4).joinToString("") { "%02x".format(it) }

    private companion object {
        const val PROBE = "clearpass-probe"
    }
}
