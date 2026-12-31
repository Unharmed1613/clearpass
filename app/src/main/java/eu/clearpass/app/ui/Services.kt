package eu.clearpass.app.ui

import android.net.Uri
import eu.clearpass.app.security.Fingerprint
import eu.clearpass.app.autofill.AutofillSetup
import eu.clearpass.app.autofill.WaitingLogins
import eu.clearpass.app.backup.VaultCopy
import eu.clearpass.app.cloud.CloudBackup
import eu.clearpass.app.cloud.GoogleAccess
import eu.clearpass.app.session.VaultSession
import eu.clearpass.app.settings.SettingsStore
import eu.clearpass.app.settings.VaultLocation
import eu.clearpass.app.store.BackupCopy
import eu.clearpass.app.vault.Vault
import java.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

/** What the file picker returned, made usable. */
interface PickedFiles {
    /** Keeps the access to a vault file. Null if clearpass may not save to it. */
    suspend fun vault(uri: Uri): VaultLocation?

    /** Keeps the access to a folder for backup copies. False if that is not possible. */
    fun folder(uri: Uri): Boolean

    /** The content of a file that is needed only once. Null if it cannot be read or is far too large for an export. */
    suspend fun read(uri: Uri): ByteArray?

    /** Gives back an access that is not needed after all. */
    fun release(uri: String)
}

/** Everything the screens use. Lives as long as the app, so that work goes on when a screen closes. */
class Services(
    val scope: CoroutineScope,
    val session: VaultSession,
    val settings: SettingsStore,
    val fingerprint: Fingerprint,
    val files: PickedFiles,
    val clock: Clock,
    val bootCount: Int,
    /** Copies to the clipboard, which is cleared after a while. The flag marks secrets. */
    val copy: (text: String, sensitive: Boolean) -> Unit,
    val backups: (VaultLocation) -> List<BackupCopy>,
    val saveBackup: suspend (copy: BackupCopy, to: Uri) -> Boolean,
    val backupFailed: StateFlow<Boolean>,
    /** Writes the newest state to a file of its own. False if it is not completely there afterwards. */
    val exportVault: suspend (vault: VaultLocation, to: Uri) -> Boolean,
    val cloud: CloudBackup,
    val google: GoogleAccess,
    /** The copy that Android brought back from its own backup, if there is one. */
    val googleCopy: suspend () -> VaultCopy?,
    /** How much work unlocking may take on this device. */
    val measureRounds: suspend () -> Long,
    val measureUnlock: suspend (Vault) -> Long,
    /** Call before opening a file picker, so that it does not count as leaving the app. */
    val pickerOpened: () -> Unit,
    val autofill: AutofillSetup,
) {
    /** A login from another app on its way into the vault. */
    val waitingLogin = WaitingLogins(scope)

    val navigator = Navigator()

    /** Whether the fingerprint prompt may open by itself. Not right after the user locked the vault. */
    var askForFingerprint = true

    /** The vault whose unlocking time was already measured since the app started. */
    var measuredVault: VaultLocation? = null
}
