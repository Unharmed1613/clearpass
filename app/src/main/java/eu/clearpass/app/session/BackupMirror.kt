package eu.clearpass.app.session

import eu.clearpass.app.settings.SettingsStore
import eu.clearpass.app.settings.VaultLocation
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Copies the backup copies to the folder the user picked, after each save. Runs on its own and never holds up saving. */
class BackupMirror(
    scope: CoroutineScope, session: VaultSession, settings: SettingsStore, copy: suspend (folder: String, location: VaultLocation) -> Unit,
) {
    private val _failed = MutableStateFlow(false)

    /** The last attempt did not work, for example because the folder is gone. */
    val failed: StateFlow<Boolean> = _failed.asStateFlow()

    init {
        scope.launch {
            combine(session.state, settings.data) { state, now ->
                Triple((state as? SessionState.Open)?.takeIf { it.sync == SyncState.InFile }?.vault, now.backupFolder, now.location)
            }.distinctUntilChanged().conflate().collect { (vault, folder, location) ->
                if (folder == null) _failed.value = false
                if (vault == null || folder == null || location == null) return@collect
                _failed.value = try {
                    copy(folder, location)
                    false
                } catch (_: IOException) {
                    true
                }
            }
        }
    }
}
