package eu.clearpass.app.settings

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import java.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Keeps the settings in [file], whose name must end in `.preferences_pb`. A damaged file counts as empty: the vault can be picked again. */
class DataStoreSettings(file: File, scope: CoroutineScope) : SettingsStore {
    private val store = PreferenceDataStoreFactory.create(ReplaceFileCorruptionHandler { emptyPreferences() }, scope = scope) { file }

    override val data: Flow<AppSettings> = store.data.map { it.toSettings() }

    override suspend fun update(change: (AppSettings) -> AppSettings) {
        store.edit { it.put(change(it.toSettings())) }
    }

    private fun Preferences.toSettings(): AppSettings {
        val default = AppSettings()
        val uri = this[LOCATION_URI]
        val name = this[LOCATION_NAME]
        val dir = this[LOCATION_DIR]
        val iv = this[SEALED_IV]
        val sealed = this[SEALED_PASSWORD]
        return AppSettings(
            location = if (uri != null && name != null && dir != null) VaultLocation(uri, name, dir) else null,
            lockAfterLeavingSeconds = this[LOCK_LEAVING] ?: default.lockAfterLeavingSeconds,
            lockOnScreenOff = this[LOCK_SCREEN_OFF] ?: default.lockOnScreenOff,
            lockAfterIdleSeconds = this[LOCK_IDLE] ?: default.lockAfterIdleSeconds,
            clearClipboardSeconds = this[CLEAR_CLIPBOARD] ?: default.clearClipboardSeconds,
            sealedPassword = if (iv != null && sealed != null) SealedPassword(iv, sealed) else null,
            lastPasswordUnlock = this[LAST_PASSWORD]?.let(Instant::ofEpochMilli),
            lastPasswordBoot = this[LAST_BOOT],
            fasterUnlockDeclined = this[FASTER_DECLINED] ?: default.fasterUnlockDeclined,
            backupFolder = this[BACKUP_FOLDER],
            googleBackup = this[GOOGLE_BACKUP] ?: default.googleBackup,
            neverFill = this[NEVER_FILL] ?: default.neverFill,
        )
    }

    private fun MutablePreferences.put(s: AppSettings) {
        fun <T> set(key: Preferences.Key<T>, value: T?) {
            if (value == null) remove(key) else this[key] = value
        }
        set(LOCATION_URI, s.location?.uri)
        set(LOCATION_NAME, s.location?.name)
        set(LOCATION_DIR, s.location?.dir)
        set(LOCK_LEAVING, s.lockAfterLeavingSeconds)
        set(LOCK_SCREEN_OFF, s.lockOnScreenOff)
        set(LOCK_IDLE, s.lockAfterIdleSeconds)
        set(CLEAR_CLIPBOARD, s.clearClipboardSeconds)
        set(SEALED_IV, s.sealedPassword?.iv)
        set(SEALED_PASSWORD, s.sealedPassword?.bytes)
        set(LAST_PASSWORD, s.lastPasswordUnlock?.toEpochMilli())
        set(LAST_BOOT, s.lastPasswordBoot)
        set(FASTER_DECLINED, s.fasterUnlockDeclined)
        set(BACKUP_FOLDER, s.backupFolder)
        set(GOOGLE_BACKUP, s.googleBackup)
        set(NEVER_FILL, s.neverFill.takeIf { it.isNotEmpty() })
    }

    private companion object {
        val LOCATION_URI = stringPreferencesKey("location_uri")
        val LOCATION_NAME = stringPreferencesKey("location_name")
        val LOCATION_DIR = stringPreferencesKey("location_dir")
        val LOCK_LEAVING = intPreferencesKey("lock_after_leaving")
        val LOCK_SCREEN_OFF = booleanPreferencesKey("lock_on_screen_off")
        val LOCK_IDLE = intPreferencesKey("lock_after_idle")
        val CLEAR_CLIPBOARD = intPreferencesKey("clear_clipboard")
        val SEALED_IV = byteArrayPreferencesKey("sealed_iv")
        val SEALED_PASSWORD = byteArrayPreferencesKey("sealed_password")
        val LAST_PASSWORD = longPreferencesKey("last_password_unlock")
        val LAST_BOOT = intPreferencesKey("last_password_boot")
        val FASTER_DECLINED = booleanPreferencesKey("faster_unlock_declined")
        val BACKUP_FOLDER = stringPreferencesKey("backup_folder")
        val GOOGLE_BACKUP = booleanPreferencesKey("google_backup")
        val NEVER_FILL = stringSetPreferencesKey("never_fill")
    }
}
