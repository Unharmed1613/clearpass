package eu.clearpass.app.settings

import java.time.Instant
import kotlinx.coroutines.flow.Flow

/** [dir] is the vault's own folder below `filesDir/vaults`. */
data class VaultLocation(val uri: String, val name: String, val dir: String)

/** The master password, encrypted with a key that only a fingerprint opens. */
class SealedPassword(val iv: ByteArray, val bytes: ByteArray) {
    override fun equals(other: Any?) = other is SealedPassword && iv.contentEquals(other.iv) && bytes.contentEquals(other.bytes)
    override fun hashCode() = bytes.contentHashCode()
}

data class AppSettings(
    val location: VaultLocation? = null,
    val lockAfterLeavingSeconds: Int = 60,
    val lockOnScreenOff: Boolean = true,
    val lockAfterIdleSeconds: Int = 300,
    val clearClipboardSeconds: Int = 30,
    /** Null if unlocking with a fingerprint is off. */
    val sealedPassword: SealedPassword? = null,
    val lastPasswordUnlock: Instant? = null,
    val lastPasswordBoot: Int? = null,
    val fasterUnlockDeclined: Boolean = false,
    val backupFolder: String? = null,
) {
    companion object {
        val LEAVING_CHOICES = listOf(0, 60, 300, 900)
        val IDLE_CHOICES = listOf(60, 300, 900)
        val CLIPBOARD_CHOICES = listOf(15, 30, 60, 120)
    }
}

interface SettingsStore {
    val data: Flow<AppSettings>
    suspend fun update(change: (AppSettings) -> AppSettings)
}
