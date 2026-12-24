package eu.clearpass.app.security

import android.app.Activity
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import eu.clearpass.app.R
import eu.clearpass.app.settings.SealedPassword
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

sealed interface FingerprintResult {
    class Password(val value: String) : FingerprintResult
    data object Cancelled : FingerprintResult

    /** Too many attempts. */
    data object LockedOut : FingerprintResult

    /** A finger was added or the key is gone. The master password is needed. */
    data object Invalidated : FingerprintResult
}

/** Unlocking with a fingerprint. An interface, so that screens can be tested without a sensor. */
interface Fingerprint {
    val available: Boolean

    /** Encrypts the master password after the user confirmed it with a fingerprint. Null if that did not happen. */
    suspend fun seal(activity: Activity, masterPassword: String): SealedPassword?
    suspend fun open(activity: Activity, sealed: SealedPassword): FingerprintResult
    fun forget()
}

/** The key never leaves the Android keystore, works only right after a strong biometric check, and dies when a finger is added. */
class FingerprintKey(private val context: Context, private val alias: String = "master-password") : Fingerprint {
    private val keyStore by lazy { KeyStore.getInstance(STORE).apply { load(null) } }

    override val available: Boolean
        get() = BiometricManager.from(context).canAuthenticate(BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS

    override suspend fun seal(activity: Activity, masterPassword: String): SealedPassword? {
        return try {
            val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.ENCRYPT_MODE, newKey()) }
            val confirmed = (confirm(activity, cipher) as? Confirmation.Done)?.cipher ?: return null
            val bytes = masterPassword.toByteArray()
            try {
                SealedPassword(confirmed.iv, confirmed.doFinal(bytes))
            } finally {
                bytes.fill(0)
            }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: ProviderException) {
            null // Some devices report keystore trouble this way.
        }
    }

    override suspend fun open(activity: Activity, sealed: SealedPassword): FingerprintResult {
        try {
            val key = keyStore.getKey(alias, null) as? SecretKey ?: return invalidated()
            val cipher = Cipher.getInstance(CIPHER).apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, sealed.iv)) }
            return when (val result = confirm(activity, cipher)) {
                is Confirmation.Done -> {
                    val bytes = result.cipher.doFinal(sealed.bytes)
                    FingerprintResult.Password(String(bytes)).also { bytes.fill(0) }
                }
                Confirmation.LockedOut -> FingerprintResult.LockedOut
                Confirmation.Cancelled -> FingerprintResult.Cancelled
            }
        } catch (_: KeyPermanentlyInvalidatedException) {
            return invalidated()
        } catch (_: GeneralSecurityException) {
            return invalidated()
        } catch (_: ProviderException) {
            return invalidated()
        }
    }

    private fun invalidated(): FingerprintResult {
        forget()
        return FingerprintResult.Invalidated
    }

    override fun forget() {
        try {
            keyStore.deleteEntry(alias)
        } catch (_: GeneralSecurityException) {
            // Nothing there, or already unusable.
        }
    }

    internal fun newKey(): SecretKey {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                return generate(strongBox = true)
            } catch (_: StrongBoxUnavailableException) {
                // Not every device has one.
            }
        }
        return generate(strongBox = false)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) spec.setIsStrongBoxBacked(strongBox)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, STORE).apply { init(spec.build()) }.generateKey()
    }

    private sealed interface Confirmation {
        class Done(val cipher: Cipher) : Confirmation
        data object Cancelled : Confirmation
        data object LockedOut : Confirmation
    }

    private suspend fun confirm(activity: Activity, cipher: Cipher): Confirmation = suspendCancellableCoroutine { waiting ->
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
                finish(result.cryptoObject?.cipher?.let { Confirmation.Done(it) } ?: Confirmation.Cancelled)

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = finish(
                if (errorCode == BiometricPrompt.ERROR_LOCKOUT || errorCode == BiometricPrompt.ERROR_LOCKOUT_PERMANENT) Confirmation.LockedOut
                else Confirmation.Cancelled,
            )

            private fun finish(result: Confirmation) {
                if (waiting.isActive) waiting.resume(result)
            }
        }
        val prompt = BiometricPrompt(activity as FragmentActivity, ContextCompat.getMainExecutor(activity), callback)
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.fingerprint_title))
            .setNegativeButtonText(activity.getString(R.string.fingerprint_use_password))
            .setAllowedAuthenticators(BIOMETRIC_STRONG)
            .setConfirmationRequired(false)
            .build()
        prompt.authenticate(info, BiometricPrompt.CryptoObject(cipher))
        waiting.invokeOnCancellation { ContextCompat.getMainExecutor(activity).execute { prompt.cancelAuthentication() } }
    }

    private companion object {
        const val STORE = "AndroidKeyStore"
        const val CIPHER = "AES/GCM/NoPadding"
        const val TAG_BITS = 128
    }
}
