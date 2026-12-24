package eu.clearpass.app.session

import eu.clearpass.app.settings.AppSettings
import java.time.Duration
import java.time.Instant

/** Why a fingerprint is not enough. */
enum class PasswordReason { NOT_SET_UP, RESTARTED, TWO_WEEKS, CLOCK_CHANGED }

/** So that nobody forgets the master password. */
private val PASSWORD_INTERVAL = Duration.ofDays(14)

/** Null if the fingerprint is enough. */
fun passwordNeeded(settings: AppSettings, now: Instant, bootCount: Int): PasswordReason? {
    val last = settings.lastPasswordUnlock
    return when {
        settings.sealedPassword == null -> PasswordReason.NOT_SET_UP
        last == null || settings.lastPasswordBoot != bootCount -> PasswordReason.RESTARTED
        now < last -> PasswordReason.CLOCK_CHANGED
        now >= last + PASSWORD_INTERVAL -> PasswordReason.TWO_WEEKS
        else -> null
    }
}
