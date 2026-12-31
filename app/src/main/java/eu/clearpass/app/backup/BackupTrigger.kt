package eu.clearpass.app.backup

import eu.clearpass.app.session.SessionState
import eu.clearpass.app.session.SyncState
import eu.clearpass.app.session.VaultSession
import eu.clearpass.app.settings.SettingsStore
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Calls [refresh] when the app starts, after each save that reached the vault file, and when the setting changes. Never holds up saving. */
class BackupTrigger(scope: CoroutineScope, session: VaultSession, settings: SettingsStore, refresh: suspend () -> Unit) {
    init {
        scope.launch {
            combine(session.state, settings.data) { state, now ->
                Triple((state as? SessionState.Open)?.takeIf { it.sync == SyncState.InFile }?.vault, now.googleBackup, now.location)
            }.distinctUntilChanged().conflate().collect {
                try {
                    refresh()
                } catch (_: IOException) {
                    // The device is full. The next save tries again.
                }
            }
        }
    }
}
