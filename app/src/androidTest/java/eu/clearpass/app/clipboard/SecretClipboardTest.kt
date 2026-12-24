package eu.clearpass.app.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Needs the screen: only the app in front may read the clipboard. */
@RunWith(AndroidJUnit4::class)
class SecretClipboardTest {
    private lateinit var scenario: ActivityScenario<ComponentActivity>
    private lateinit var clipboard: SecretClipboard

    @Before fun start() {
        scenario = ActivityScenario.launch(ComponentActivity::class.java)
        waitUntil { onActivity { it.hasWindowFocus() } }
        onActivity { clipboard = SecretClipboard(it.applicationContext) }
    }

    @After fun stop() {
        onActivity { clipboard.clear() }
        scenario.close()
    }

    private fun <T> onActivity(block: (ComponentActivity) -> T): T {
        var result: Result<T>? = null
        scenario.onActivity { result = runCatching { block(it) } }
        return result!!.getOrThrow()
    }

    /** The emulator puts an empty clip of the computer in the place of a cleared one. */
    private fun clip(): ClipData? = onActivity { (it.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip }
    private fun text() = clip()?.getItemAt(0)?.text?.toString().orEmpty()

    private fun waitUntil(millis: Long = 5000, condition: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + millis
        while (!condition()) {
            assertTrue("Timed out", SystemClock.elapsedRealtime() < end)
            Thread.sleep(50)
        }
    }

    private fun copy(text: String, sensitive: Boolean = true, seconds: Int = 2) = onActivity { clipboard.copy(text, sensitive, seconds) }

    @Test fun marksSecretsAsSensitive() {
        fun isMarked(sensitive: Boolean) = clipboard.clipOf("nur ein Test", sensitive).description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true
        assertTrue(isMarked(true))
        assertFalse(isMarked(false))
    }

    @Test fun clearsAfterTheSetTime() {
        copy("nur ein Test")
        Thread.sleep(1000)
        assertEquals("nur ein Test", text())
        waitUntil { text().isEmpty() }
    }

    @Test fun secondCopyStartsTheTimeAgain() {
        copy("eins", seconds = 3)
        Thread.sleep(2000)
        copy("zwei", seconds = 3)
        Thread.sleep(2000)
        assertEquals("zwei", text())
        waitUntil { text().isEmpty() }
    }

    @Test fun userNameIsClearedToo() {
        copy("name", sensitive = false)
        waitUntil { text().isEmpty() }
    }
}
