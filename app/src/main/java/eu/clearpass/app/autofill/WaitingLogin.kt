package eu.clearpass.app.autofill

import android.content.pm.PackageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What the user typed elsewhere and wants to keep. */
class WaitingLogin(val target: FillTarget, val login: Login)

/** Holds it only in memory until clearpass has opened, and not for long. */
class WaitingLogins(private val scope: CoroutineScope) {
    private var waiting: WaitingLogin? = null
    private var forget: Job? = null

    fun put(login: WaitingLogin) {
        waiting = login
        forget?.cancel()
        forget = scope.launch {
            delay(60_000)
            waiting = null
        }
    }

    fun take(): WaitingLogin? = waiting.also {
        waiting = null
        forget?.cancel()
    }
}

/** What the user knows it by. */
fun FillTarget.shownName(packages: PackageManager): String = when (this) {
    is FillTarget.Web -> host
    is FillTarget.App -> packages.appName(packageName)
}

/** Whether there is something for the fields on the screen. */
fun Login.fills(ids: FillIds): Boolean = (ids.password != null && password.isNotEmpty()) || (ids.userName != null && userName.isNotEmpty())
