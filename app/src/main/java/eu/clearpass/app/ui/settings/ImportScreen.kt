package eu.clearpass.app.ui.settings

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.clearpass.app.R
import eu.clearpass.app.importing.ExportFile
import eu.clearpass.app.importing.ExportSource
import eu.clearpass.app.importing.ImportPlan
import eu.clearpass.app.importing.addImported
import eu.clearpass.app.importing.planImport
import eu.clearpass.app.importing.readExport
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.VaultActions
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearOutlinedButton
import eu.clearpass.app.ui.components.ClearScreen
import eu.clearpass.app.ui.components.ScrollingContent
import eu.clearpass.app.ui.components.rememberOpenFile
import eu.clearpass.app.ui.setup.ErrorText
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.vault.Vault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Holds passwords from the file, so it is only kept as long as the screen is open. */
private sealed interface ImportStep {
    class Choose(val problem: Int? = null) : ImportStep
    data object Reading : ImportStep
    class Preview(val file: ExportFile.Readable, val plan: ImportPlan) : ImportStep
    class Done(val added: Int) : ImportStep
}

@Composable
fun ImportScreen(actions: VaultActions, vault: Vault) {
    val services = actions.services
    // Ends with the screen, and with it whatever was read.
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<ImportStep>(ImportStep.Choose()) }
    val choose = rememberOpenFile(services) { uri ->
        step = ImportStep.Reading
        scope.launch { step = preview(services, vault, uri) }
    }

    ClearScreen(stringResource(R.string.import_title), { services.navigator.back() }) {
        ScrollingContent {
            when (val now = step) {
                is ImportStep.Choose, ImportStep.Reading -> {
                    Text(stringResource(R.string.import_intro))
                    (now as? ImportStep.Choose)?.problem?.let { ErrorText(it) }
                    ClearButton(stringResource(R.string.import_choose), choose, busy = now is ImportStep.Reading)
                    ClearCard {
                        HowTo(R.string.import_bitwarden, R.string.import_bitwarden_how)
                        HowTo(R.string.import_chrome, R.string.import_chrome_how)
                        HowTo(R.string.import_firefox, R.string.import_firefox_how)
                    }
                }
                is ImportStep.Preview -> {
                    val new = now.plan.new.size
                    Text(stringResource(R.string.import_found, stringResource(now.file.source.label)))
                    if (new > 0) Headline(pluralStringResource(R.plurals.import_new, new, new))
                    if (new == 0) Headline(stringResource(R.string.import_all_known))
                    else if (now.plan.known > 0) Text(pluralStringResource(R.plurals.import_known, now.plan.known, now.plan.known))
                    if (new > 0) ClearButton(stringResource(R.string.import_add), {
                        var added = 0
                        actions.edit({ step = ImportStep.Done(added) }) { time ->
                            // Looks again, because the vault can have changed since the preview.
                            val items = planImport(now.file.items).new
                            added = items.size
                            addImported(items, time)
                        }
                    })
                    if (new == 0) Text(stringResource(R.string.import_delete))
                    ClearOutlinedButton(stringResource(R.string.import_choose_other), choose)
                }
                is ImportStep.Done -> {
                    Text(stringResource(R.string.import_done))
                    Headline(pluralStringResource(R.plurals.import_added, now.added, now.added))
                    Text(stringResource(R.string.import_delete))
                    ClearButton(stringResource(R.string.import_finish), { services.navigator.reset() })
                }
            }
        }
    }
}

@Composable
private fun HowTo(program: Int, text: Int) = Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
    Text(stringResource(program), color = LocalClearColors.current.mark, style = MaterialTheme.typography.labelMedium)
    Text(stringResource(text))
}

@Composable
private fun Headline(text: String) = Text(
    text, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = LocalClearColors.current.heading, style = MaterialTheme.typography.titleLarge,
)

private val ExportSource.label get() = when (this) {
    ExportSource.BITWARDEN -> R.string.import_bitwarden
    ExportSource.CHROME -> R.string.import_chrome
    ExportSource.FIREFOX -> R.string.import_firefox
}

private suspend fun preview(services: Services, vault: Vault, uri: Uri): ImportStep {
    val bytes = services.files.read(uri) ?: return ImportStep.Choose(R.string.import_unreadable)
    return withContext(Dispatchers.Default) {
        when (val file = readExport(bytes)) {
            ExportFile.Unknown -> ImportStep.Choose(R.string.import_unknown)
            ExportFile.Encrypted -> ImportStep.Choose(R.string.import_encrypted)
            is ExportFile.Readable -> if (file.items.isEmpty()) ImportStep.Choose(R.string.import_empty) else ImportStep.Preview(file, vault.planImport(file.items))
        }
    }
}
