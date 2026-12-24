package eu.clearpass.app.clipboard

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import eu.clearpass.app.R

/** Keeps the app awake until the clipboard is empty. Without it Android can freeze the app as soon as another one is in front. */
class ClipboardClearService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var deadline = 0L

    /** Looks at the clock again and again, because a single long delay stops counting while the device sleeps. */
    private val tick = object : Runnable {
        override fun run() {
            val left = deadline - SystemClock.elapsedRealtime()
            if (left <= 0) finish() else handler.postDelayed(this, left.coerceAtMost(1000))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        handler.removeCallbacks(tick)
        deadline = if (intent == null || intent.action == ACTION_NOW) 0 else SystemClock.elapsedRealtime() + intent.getIntExtra(EXTRA_SECONDS, 0) * 1000L
        tick.run()
        return START_NOT_STICKY
    }

    /** Android allows three minutes. The longest setting is shorter, so this is only a safety net. */
    override fun onTimeout(startId: Int) = finish()

    private fun finish() {
        handler.removeCallbacks(tick)
        SecretClipboard(this).clear()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun notification() = NotificationCompat.Builder(this, CHANNEL).run {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.clipboard_channel), NotificationManager.IMPORTANCE_LOW))
        val now = Intent(this@ClipboardClearService, ClipboardClearService::class.java).setAction(ACTION_NOW)
        setSmallIcon(R.drawable.ic_lock)
        setContentTitle(getString(R.string.clipboard_clearing))
        setVisibility(NotificationCompat.VISIBILITY_SECRET)
        addAction(0, getString(R.string.clipboard_clear_now), PendingIntent.getForegroundService(this@ClipboardClearService, 0, now, PendingIntent.FLAG_IMMUTABLE))
        build()
    }

    companion object {
        private const val CHANNEL = "clipboard"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_NOW = "eu.clearpass.app.CLEAR_NOW"
        private const val EXTRA_SECONDS = "seconds"

        fun start(context: Context, seconds: Int) =
            ContextCompat.startForegroundService(context, Intent(context, ClipboardClearService::class.java).putExtra(EXTRA_SECONDS, seconds))
    }
}
