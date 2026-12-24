package eu.clearpass.app.session

import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.SealedPassword
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnlockPolicyTest {
    private val t0 = Instant.parse("2027-01-02T09:00:00Z")
    private val settings = AppSettings(sealedPassword = SealedPassword(byteArrayOf(1), byteArrayOf(2)), lastPasswordUnlock = t0, lastPasswordBoot = 7)

    @Test fun fingerprintIsEnoughWithinTwoWeeks() {
        assertNull(passwordNeeded(settings, t0, 7))
        assertNull(passwordNeeded(settings, t0 + Duration.ofDays(14) - Duration.ofHours(1), 7))
    }

    @Test fun passwordAfterFourteenDays() =
        assertEquals(PasswordReason.TWO_WEEKS, passwordNeeded(settings, t0 + Duration.ofDays(14), 7))

    @Test fun passwordAfterRestart() = assertEquals(PasswordReason.RESTARTED, passwordNeeded(settings, t0.plusSeconds(60), 8))

    @Test fun clockSetBackNeedsPassword() = assertEquals(PasswordReason.CLOCK_CHANGED, passwordNeeded(settings, t0.minusSeconds(1), 7))

    @Test fun withoutSealedPassword() =
        assertEquals(PasswordReason.NOT_SET_UP, passwordNeeded(settings.copy(sealedPassword = null), t0, 7))

    /** Should not happen. If it does, the safe answer is the master password. */
    @Test fun neverUnlockedWithPassword() =
        assertEquals(PasswordReason.RESTARTED, passwordNeeded(settings.copy(lastPasswordUnlock = null, lastPasswordBoot = null), t0, 7))
}
