package eu.clearpass.app.ui.unlock

import android.app.Activity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.withResumed
import eu.clearpass.app.R
import eu.clearpass.app.security.FingerprintResult
import eu.clearpass.app.session.PasswordReason
import eu.clearpass.app.session.UnlockResult
import eu.clearpass.app.session.passwordNeeded
import eu.clearpass.app.settings.AppSettings
import eu.clearpass.app.settings.tryUpdate
import eu.clearpass.app.ui.Services
import eu.clearpass.app.ui.components.CheckRow
import eu.clearpass.app.ui.components.ClearButton
import eu.clearpass.app.ui.components.ClearCard
import eu.clearpass.app.ui.components.ClearOutlinedButton
import eu.clearpass.app.ui.components.PasswordField
import eu.clearpass.app.ui.setup.ErrorText
import eu.clearpass.app.ui.setup.errorText
import eu.clearpass.app.ui.theme.LocalClearColors
import eu.clearpass.app.vault.OpenError
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch

/** Keeps the password for the next time, after the user confirmed it with a fingerprint. */
suspend fun Services.sealPassword(activity: Activity?, password: String) {
    val sealed = fingerprint.seal(activity ?: return, password) ?: return
    settings.tryUpdate { if (it.location == null) it else it.copy(sealedPassword = sealed) }
}

/** Entering the master password, used for opening a file for the first time and for unlocking. */
class Unlocking(
    private val services: Services, private val activity: Activity?, private val open: suspend (password: String, byFingerprint: Boolean) -> UnlockResult,
) {
    val password = TextFieldState()
    var useFingerprintNextTime by mutableStateOf(false)
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Int?>(null)

    /** Counts up whenever something went wrong. */
    var failures by mutableIntStateOf(0)
        private set

    fun submit() {
        if (password.text.isNotEmpty()) start(password.text.toString(), byFingerprint = false)
    }

    /** Goes on even if the screen closes. */
    fun start(text: String, byFingerprint: Boolean) {
        if (busy) return
        busy = true
        error = null
        services.scope.launch {
            val result = open(text, byFingerprint)
            busy = false
            password.clearText()
            if (result == UnlockResult.Ok) {
                if (useFingerprintNextTime && !byFingerprint) services.sealPassword(activity, text)
                return@launch
            }
            // The master password was changed elsewhere, so the kept one is of no use any more.
            if (byFingerprint && result == UnlockResult.Failed(OpenError.WrongPasswordOrDamaged)) services.settings.tryUpdate { it.copy(sealedPassword = null) }
            fail(result.errorText())
        }
    }

    fun fail(text: Int?) {
        error = text
        failures++
    }
}

@Composable
fun rememberUnlocking(services: Services, open: suspend (password: String, byFingerprint: Boolean) -> UnlockResult): Unlocking {
    val activity = LocalActivity.current
    return remember(activity) { Unlocking(services, activity, open) }
}

@Composable
fun UnlockScreen(services: Services, settings: AppSettings, vaultName: String) {
    val activity = LocalActivity.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val screen = rememberCoroutineScope()
    val unlocking = rememberUnlocking(services) { password, byFingerprint -> services.session.unlock(password, byFingerprint) }
    // The screen can stay open for days in the background, so the rules are checked again each time.
    var now by remember { mutableStateOf(services.clock.instant()) }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { now = services.clock.instant() }
    val available = remember(settings, now) { services.fingerprint.available }
    val reason = remember(settings, now) { passwordNeeded(settings, now, services.bootCount) }
    val sealed = settings.sealedPassword.takeIf { available && reason == null }

    suspend fun askForFingerprint() {
        if (unlocking.busy || activity == null || sealed == null) return
        if (passwordNeeded(settings, services.clock.instant(), services.bootCount) != null) return
        when (val result = services.fingerprint.open(activity, sealed)) {
            is FingerprintResult.Password -> unlocking.start(result.value, byFingerprint = true)
            FingerprintResult.Cancelled -> Unit
            FingerprintResult.LockedOut -> unlocking.fail(R.string.error_fingerprint_locked)
            FingerprintResult.Invalidated -> {
                unlocking.fail(R.string.error_fingerprint_changed)
                services.settings.tryUpdate { it.copy(sealedPassword = null) }
            }
        }
    }
    // By itself whenever the app comes to the front, but not right after the user locked it.
    LaunchedEffect(sealed == null, lifecycle) {
        if (sealed != null) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                if (services.askForFingerprint) {
                    lifecycle.withResumed { }
                    askForFingerprint()
                }
                awaitCancellation()
            } finally {
                services.askForFingerprint = true
            }
        }
    }

    Box(Modifier.fillMaxSize(), Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).widthIn(max = 480.dp).padding(24.dp), Arrangement.spacedBy(16.dp)) {
            UnlockForm(
                unlocking, vaultName, offerFingerprint = available && settings.sealedPassword == null,
                hint = when (reason) {
                    PasswordReason.RESTARTED -> R.string.reason_restarted
                    PasswordReason.TWO_WEEKS -> R.string.reason_two_weeks
                    PasswordReason.CLOCK_CHANGED -> R.string.reason_clock
                    PasswordReason.NOT_SET_UP, null -> null
                },
            )
            if (sealed != null) {
                ClearOutlinedButton(stringResource(R.string.unlock_fingerprint), { screen.launch { askForFingerprint() } }, enabled = !unlocking.busy)
            }
        }
    }
}

/** [hint] tells why a fingerprint is not enough this time. */
@Composable
fun UnlockForm(unlocking: Unlocking, vaultName: String?, offerFingerprint: Boolean, hint: Int? = null, button: Int = R.string.unlock) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(unlocking.failures) { if (unlocking.failures > 0) focus.requestFocus() }
    if (vaultName != null) Text(
        vaultName.removeSuffix(".kdbx"), Modifier.semantics { heading() },
        color = LocalClearColors.current.heading, style = MaterialTheme.typography.headlineMedium,
    )
    val error = unlocking.error
    if (error != null) ErrorText(error) else if (hint != null) Text(stringResource(hint))
    PasswordField(unlocking.password, stringResource(R.string.master_password), unlocking::submit, modifier = Modifier.focusRequester(focus))
    if (offerFingerprint) {
        ClearCard { CheckRow(stringResource(R.string.unlock_next_fingerprint), unlocking.useFingerprintNextTime) { unlocking.useFingerprintNextTime = it } }
    }
    ClearButton(stringResource(button), unlocking::submit, busy = unlocking.busy)
}
