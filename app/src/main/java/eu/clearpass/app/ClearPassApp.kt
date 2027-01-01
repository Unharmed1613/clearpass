package eu.clearpass.app

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import eu.clearpass.app.autofill.AndroidAutofillSetup
import eu.clearpass.app.backup.BackupTrigger
import eu.clearpass.app.backup.GoogleBackup
import eu.clearpass.app.clipboard.SecretClipboard
import eu.clearpass.app.cloud.CloudBackup
import eu.clearpass.app.cloud.CloudBackupJob
import eu.clearpass.app.cloud.CloudConfig
import eu.clearpass.app.cloud.CurrentVault
import eu.clearpass.app.cloud.HttpsTransport
import eu.clearpass.app.cloud.KeystoreSealer
import eu.clearpass.app.cloud.LinkStore
import eu.clearpass.app.cloud.OAuth
import eu.clearpass.app.cloud.PlayGoogleAccess
import eu.clearpass.app.cloud.vaultId
import eu.clearpass.app.security.FingerprintKey
import eu.clearpass.app.session.AutoLock
import eu.clearpass.app.session.BackupMirror
import eu.clearpass.app.session.VaultPlaces
import eu.clearpass.app.session.VaultSession
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.DataStoreSettings
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.BackupCopy
import eu.clearpass.app.store.BackupFolder
import eu.clearpass.app.store.SafVaultFile
import eu.clearpass.app.store.VaultStorage
import eu.clearpass.app.store.VaultStore
import eu.clearpass.app.ui.Services
import eu.clearpass.app.vault.KdfTuning
import eu.clearpass.app.vault.measureUnlock
import java.io.File
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Builds everything once and keeps it as long as the process lives. */
class ClearPassApp : Application() {
    lateinit var services: Services
        private set
    lateinit var autoLock: AutoLock
        private set

    override fun onCreate() {
        super.onCreate()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val store = DataStoreSettings(File(filesDir, "settings.preferences_pb"), CoroutineScope(SupervisorJob() + Dispatchers.IO))
        val clock = Clock.systemUTC()
        val bootCount = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)
        val files = PersistedFiles(contentResolver)
        val clipboard = SecretClipboard(this)
        fun storage(location: VaultLocation) = VaultStorage(folder(location))
        val google = GoogleBackup(File(filesDir, GoogleBackup.FOLDER), store, clock) { storage(it) }
        lateinit var cloud: CloudBackup
        val places = object : VaultPlaces {
            override fun store(location: VaultLocation) = VaultStore(file(location), storage(location), clock)
            override fun file(location: VaultLocation) = SafVaultFile(contentResolver, Uri.parse(location.uri))
            override fun deleteCopies(location: VaultLocation) {
                folder(location).deleteRecursively()
            }
            override suspend fun endBackups() {
                cloud.disconnectAll()
                withContext(Dispatchers.IO) { google.delete() }
            }
            override fun release(uri: String) = files.release(uri)
        }
        val session = VaultSession(scope, store, clock, bootCount, places)

        var settings = AppSettings()
        autoLock = AutoLock(scope, SystemClock::elapsedRealtime, { settings }, session::lock)
        scope.launch {
            store.data.collect {
                settings = it
                autoLock.onSettingsChanged()
            }
        }
        // Typing on the on-screen keyboard does not count as touching the app.
        scope.launch { session.editor.collect { autoLock.onTouched() } }
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = autoLock.onScreenOff()
        }, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)

        val mirror = BackupMirror(scope, session, store) { folder, location ->
            BackupFolder(contentResolver, Uri.parse(folder)).mirror(withContext(Dispatchers.IO) { storage(location).backups() })
        }
        val playServices = PlayGoogleAccess(this)
        cloud = CloudBackup(
            CloudConfig.REGISTERED, LinkStore(File(noBackupFilesDir, "cloud-links"), KeystoreSealer),
            OAuth(CloudConfig.REGISTERED, packageName, HttpsTransport, clock::millis), playServices, HttpsTransport,
            vault = {
                withContext(Dispatchers.IO) {
                    // What the vault file has for certain, not what may still change.
                    store.data.first().location?.let { at -> storage(at).base?.let { CurrentVault(vaultId(at.dir), it) } }
                }
            },
            clock, schedule = { CloudBackupJob.schedule(this) }, cancelScheduled = { CloudBackupJob.cancel(this) },
        )
        BackupTrigger(scope, session, store) {
            cloud.changed()
            google.refresh()
        }
        services = Services(
            scope, session, store, FingerprintKey(this), files, clock, bootCount,
            copy = { text, sensitive -> clipboard.copy(text, sensitive, settings.clearClipboardSeconds) },
            backups = { storage(it).backups() }, saveBackup = ::saveBackup, backupFailed = mirror.failed,
            exportVault = { location, to ->
                val bytes = withContext(Dispatchers.IO) { storage(location).latest }
                val file = SafVaultFile(contentResolver, to)
                try {
                    if (bytes != null) file.write(bytes)
                    bytes != null && file.read().contentEquals(bytes)
                } catch (_: IOException) {
                    false
                }
            },
            cloud = cloud, google = playServices, googleCopy = google::read,
            measureRounds = { withContext(Dispatchers.Default) { KdfTuning.roundsFor(KdfTuning.measure(), KdfTuning.MIN_ROUNDS) } },
            measureUnlock = { vault -> withContext(Dispatchers.Default) { vault.measureUnlock() } },
            pickerOpened = { autoLock.pickerOpened() }, autofill = AndroidAutofillSetup(this),
        )
    }

    private fun folder(location: VaultLocation) = File(File(filesDir, "vaults"), location.dir)

    private suspend fun saveBackup(copy: BackupCopy, to: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            (contentResolver.openOutputStream(to, "wt") ?: throw IOException("Cannot write")).use { out -> copy.file.inputStream().use { it.copyTo(out) } }
            true
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            false // Other apps can fail in any way.
        }
    }
}
