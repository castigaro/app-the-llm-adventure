package com.appsonar.thellmadventure.background

import android.app.Notification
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
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.appsonar.thellmadventure.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * Keeps the app and network connection alive while a long AI request runs.
 * Without a foreground service Android may freeze a minimized app and cut its
 * connection – the request is then paid for, the answer lost.
 *
 * The service does no work itself: [during] runs the work at the caller
 * and only counts whether anyone still needs the service.
 */
class AiService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Mandatory after startForegroundService – even if the work is already done.
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type)
        lastStartId = startId
        instance = this
        if (open.get() == 0) finish() else keepAwake()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instance = null
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    /** With the start id: a new start that was only just requested stays in place. */
    private fun finish() {
        stopSelf(lastStartId)
    }

    private fun keepAwake() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:ki")
            .apply { acquire(MAX_AWAKE_MS) }
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.ai_service_channel), NotificationManager.IMPORTANCE_LOW)
        )
        val back = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_ai_service)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.ai_service_text))
            .setContentIntent(back)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "LlmAdventure"
        private const val CHANNEL = "ki"
        private const val NOTIFICATION_ID = 1
        private const val MAX_AWAKE_MS = 15 * 60 * 1000L

        private val open = AtomicInteger(0)
        private val mainThread = Handler(Looper.getMainLooper())

        /** Read and written only on the main thread. */
        private var instance: AiService? = null

        /** Runs [work] and meanwhile keeps the app alive, also in the background. */
        fun <T> during(context: Context, work: () -> T): T {
            val app = context.applicationContext
            open.incrementAndGet()
            try {
                // Android may refuse the start from the background; then the
                // work simply runs without this protection.
                runCatching { ContextCompat.startForegroundService(app, Intent(app, AiService::class.java)) }
                    .onFailure { Log.w(TAG, "Vordergrund-Dienst nicht gestartet: $it") }
                return work()
            } finally {
                open.decrementAndGet()
                mainThread.post { if (open.get() == 0) instance?.finish() }
            }
        }
    }
}
