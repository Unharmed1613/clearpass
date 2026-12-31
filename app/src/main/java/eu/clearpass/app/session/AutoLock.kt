package eu.clearpass.app.session

import eu.clearpass.app.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Decides when to lock. A timer alone is not enough, because Android can freeze an app in the background, so the deadline
 * is checked again when coming back. [elapsed] must count on during deep sleep. All calls on one thread.
 */
class AutoLock(
    private val scope: CoroutineScope, private val elapsed: () -> Long, private val settings: () -> AppSettings, private val lock: () -> Unit,
) {
    /** Names of the screens that can be seen. */
    private val shown = mutableSetOf<String>()
    private var hiddenAt: Long? = null
    private var touchedAt = elapsed()
    private var inPicker = false
    private var timer: Job? = null

    /** Call before anything readable is shown. */
    fun onShown(screen: String = "main") {
        check()
        shown += screen
        hiddenAt = null
        inPicker = false
        touchedAt = elapsed()
        restartTimer()
    }

    fun onHidden(screen: String = "main") {
        shown -= screen
        if (shown.isNotEmpty()) return
        hiddenAt = elapsed()
        check()
        restartTimer()
    }

    fun onTouched() {
        touchedAt = elapsed()
    }

    fun onScreenOff() {
        if (settings().lockOnScreenOff) lock()
    }

    fun onSettingsChanged() = restartTimer()

    /** A file picker or similar that clearpass opened itself. Picking a file is allowed to take a minute in any case. */
    fun pickerOpened() {
        inPicker = true
    }

    /** Locks if a deadline has passed. */
    fun check() {
        if (remaining() > 0) return
        touchedAt = elapsed()
        lock()
    }

    private fun remaining(): Long {
        val settings = settings()
        val hidden = hiddenAt ?: return touchedAt + settings.lockAfterIdleSeconds * 1000L - elapsed()
        val seconds = if (inPicker) maxOf(settings.lockAfterLeavingSeconds, PICKER_SECONDS) else settings.lockAfterLeavingSeconds
        return hidden + seconds * 1000L - elapsed()
    }

    private fun restartTimer() {
        timer?.cancel()
        timer = scope.launch {
            while (true) {
                delay(remaining().coerceAtLeast(1))
                check()
                if (hiddenAt != null && remaining() <= 0) break
            }
        }
    }

    private companion object {
        const val PICKER_SECONDS = 60
    }
}
