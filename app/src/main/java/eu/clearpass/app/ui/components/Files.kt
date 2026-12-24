package eu.clearpass.app.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.compose.runtime.Composable
import eu.clearpass.app.ui.Services

/** Opens Android's file picker with a suggested name. [onPicked] is not called if the user cancels. */
@Composable
fun rememberCreateFile(services: Services, onPicked: (Uri) -> Unit): (String) -> Unit {
    val launcher = rememberLauncherForActivityResult(CreateDocument("application/octet-stream")) { if (it != null) onPicked(it) }
    return { services.pickerOpened(); launcher.launch(it) }
}

@Composable
fun rememberOpenFile(services: Services, onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) onPicked(it) }
    return { services.pickerOpened(); launcher.launch(arrayOf("*/*")) }
}

@Composable
fun rememberOpenFolder(services: Services, onPicked: (Uri) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) onPicked(it) }
    return { services.pickerOpened(); launcher.launch(null) }
}
