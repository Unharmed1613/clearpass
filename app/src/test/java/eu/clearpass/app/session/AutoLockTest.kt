package eu.clearpass.app.session

import eu.clearpass.app.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AutoLockTest {
    private var settings = AppSettings()
    private var locks = 0

    /** Time that passes without any coroutine running, as if Android had frozen the app. */
    private var frozenMillis = 0L

    private fun TestScope.autoLock(scope: CoroutineScope = backgroundScope) =
        AutoLock(scope, { testScheduler.currentTime + frozenMillis }, { settings }, { locks++ }).also { it.onShown() }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds * 1000L)
        runCurrent()
    }

    @Test fun locksOneMinuteAfterLeaving() = runTest {
        autoLock().onHidden()
        pass(59)
        assertEquals(0, locks)
        pass(1)
        assertEquals(1, locks)
    }

    @Test fun staysOpenWhileAnotherOfItsScreensIsShown() = runTest {
        val lock = autoLock()
        lock.onShown("fill")
        lock.onHidden()
        pass(100)
        assertEquals(0, locks)
        lock.onHidden("fill")
        pass(60)
        assertEquals(1, locks)
    }

    /** Turning the device creates a screen again without hiding it first. */
    @Test fun aScreenCountsOnlyOnce() = runTest {
        val lock = autoLock()
        lock.onShown()
        lock.onHidden()
        pass(60)
        assertEquals(1, locks)
    }

    @Test fun comingBackInTimeKeepsItOpen() = runTest {
        val lock = autoLock()
        lock.onHidden()
        pass(50)
        lock.onShown()
        pass(50)
        lock.onHidden()
        pass(59)
        assertEquals(0, locks)
        pass(1)
        assertEquals(1, locks)
    }

    @Test fun locksOnReturnIfTimerNeverRan() = runTest {
        val lock = autoLock(CoroutineScope(Job().apply { cancel() }))
        lock.onHidden()
        frozenMillis = 600_000
        assertEquals(0, locks)
        lock.onShown()
        assertEquals(1, locks)
    }

    @Test fun screenOffLocksAtOnce() = runTest {
        val lock = autoLock()
        lock.onScreenOff()
        assertEquals(1, locks)
        settings = settings.copy(lockOnScreenOff = false)
        lock.onScreenOff()
        assertEquals(1, locks)
    }

    @Test fun fiveMinutesWithoutTouch() = runTest {
        val lock = autoLock()
        pass(299)
        lock.onTouched()
        pass(299)
        assertEquals(0, locks)
        pass(1)
        assertEquals(1, locks)
    }

    /** Only the time after leaving counts then, even if it is set to more than the idle time. */
    @Test fun idleTimeDoesNotCountWhileHidden() = runTest {
        settings = settings.copy(lockAfterLeavingSeconds = 900)
        autoLock().onHidden()
        pass(899)
        assertEquals(0, locks)
        pass(1)
        assertEquals(1, locks)
    }

    @Test fun zeroSecondsLocksOnLeaving() = runTest {
        settings = settings.copy(lockAfterLeavingSeconds = 0)
        autoLock().onHidden()
        assertEquals(1, locks)
    }

    /** Otherwise nobody with this setting could ever pick another file. */
    @Test fun ownFilePickerIsNotLeaving() = runTest {
        settings = settings.copy(lockAfterLeavingSeconds = 0)
        val lock = autoLock()
        lock.pickerOpened()
        lock.onHidden()
        pass(59)
        assertEquals(0, locks)
        lock.onShown()
        lock.onHidden()
        assertEquals(1, locks)
    }

    @Test fun changedTimeAppliesAtOnce() = runTest {
        settings = settings.copy(lockAfterIdleSeconds = 900)
        val lock = autoLock()
        pass(10)
        settings = settings.copy(lockAfterIdleSeconds = 60)
        lock.onSettingsChanged()
        pass(50)
        assertEquals(1, locks)
    }
}
