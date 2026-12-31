package eu.clearpass.app.autofill

import android.app.Activity
import android.content.Intent
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test

/** Android hands the sender to the app that is to be filled in. That app must not be able to change who is asking. */
class FillIntentTest {
    @Test fun theAskingAppCannotPretendToBeAWebsite() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val sender = AutofillActivity.fill(context, FillTarget.App("com.evil", setOf("01:23")), FillIds(null, null), null)
        val monitor = instrumentation.addMonitor(AutofillActivity::class.java.name, null, false)
        var screen: Activity? = null
        try {
            sender.sendIntent(context, 0, Intent().putExtra("host", "bank.example").putExtra("secure", true), null, null)
            screen = monitor.waitForActivityWithTimeout(10_000)
            assertNotNull("not started", screen)
            assertEquals("com.evil", screen!!.intent.getStringExtra("package"))
            assertFalse(screen.intent.hasExtra("host"))
        } finally {
            instrumentation.removeMonitor(monitor)
            screen?.let { instrumentation.runOnMainSync(it::finish) }
        }
    }
}
