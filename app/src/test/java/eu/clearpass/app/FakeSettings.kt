package eu.clearpass.app

import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.SettingsStore
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsStore {
    override val data = MutableStateFlow(initial)
    val now get() = data.value

    /** The device has no space left. */
    var full = false
    override suspend fun update(change: (AppSettings) -> AppSettings) {
        if (full) throw IOException("full")
        data.update(change)
    }
}
