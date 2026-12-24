package eu.clearpass.app

import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

class FakeSettings(initial: AppSettings = AppSettings()) : SettingsStore {
    override val data = MutableStateFlow(initial)
    val now get() = data.value
    override suspend fun update(change: (AppSettings) -> AppSettings) = data.update(change)
}
