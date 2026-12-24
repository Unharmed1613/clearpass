package eu.clearpass.app.security

import android.os.Build
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FingerprintKeyTest {
    // An own name, so that the test never touches the key of the installed app.
    private val key = FingerprintKey(InstrumentationRegistry.getInstrumentation().targetContext, alias = "test")

    /** Without an enrolled finger Android refuses to create such a key. */
    @Test fun keyNeedsAFingerprintEachTime() {
        assumeTrue("No finger enrolled", key.available)
        try {
            val secret = key.newKey()
            val info = SecretKeyFactory.getInstance(secret.algorithm, "AndroidKeyStore").getKeySpec(secret, KeyInfo::class.java) as KeyInfo
            assertTrue(info.isUserAuthenticationRequired)
            assertTrue(info.isInvalidatedByBiometricEnrollment)
            assertTrue(info.userAuthenticationValidityDurationSeconds <= 0)
            if (Build.VERSION.SDK_INT >= 30) assertEquals(KeyProperties.AUTH_BIOMETRIC_STRONG, info.userAuthenticationType)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret) }
            val refused = runCatching { cipher.doFinal(ByteArray(16)) }.exceptionOrNull()
            assertTrue("$refused", generateSequence(refused) { it.cause }.any { it is UserNotAuthenticatedException || it is android.security.KeyStoreException })
        } finally {
            key.forget()
        }
    }

    @Test fun reportsWhetherAFingerprintCanBeUsed() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val expected = androidx.biometric.BiometricManager.from(context).canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG)
        assertEquals(expected == androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS, key.available)
        key.forget()
    }
}
