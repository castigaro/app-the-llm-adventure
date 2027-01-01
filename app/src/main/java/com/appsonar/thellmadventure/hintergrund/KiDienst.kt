package com.appsonar.thellmadventure.hintergrund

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
 * Hält App und Netzverbindung am Leben, solange eine lange KI-Anfrage läuft.
 * Ohne Vordergrund-Dienst darf Android eine minimierte App einfrieren und ihre
 * Verbindung kappen — die Anfrage ist dann bezahlt, die Antwort verloren.
 *
 * Der Dienst arbeitet selbst nichts: [waehrend] führt die Arbeit beim Aufrufer
 * aus und zählt nur mit, ob noch jemand den Dienst braucht.
 */
class KiDienst : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var letzteStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Pflicht nach startForegroundService — auch wenn die Arbeit schon fertig ist.
        val typ = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        ServiceCompat.startForeground(this, MELDUNG_ID, meldung(), typ)
        letzteStartId = startId
        instanz = this
        if (offen.get() == 0) beenden() else wachHalten()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        instanz = null
        wakeLock?.takeIf { it.isHeld }?.release()
        super.onDestroy()
    }

    /** Mit Start-Id: Ein gerade erst angeforderter neuer Start bleibt bestehen. */
    private fun beenden() {
        stopSelf(letzteStartId)
    }

    private fun wachHalten() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:ki")
            .apply { acquire(WACH_HOECHSTENS_MS) }
    }

    private fun meldung(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(KANAL, getString(R.string.ki_dienst_kanal), NotificationManager.IMPORTANCE_LOW)
        )
        val zurueck = packageManager.getLaunchIntentForPackage(packageName)?.let {
            PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
        }
        return NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(R.drawable.ic_ki_dienst)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.ki_dienst_text))
            .setContentIntent(zurueck)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val TAG = "LlmAdventure"
        private const val KANAL = "ki"
        private const val MELDUNG_ID = 1
        private const val WACH_HOECHSTENS_MS = 15 * 60 * 1000L

        private val offen = AtomicInteger(0)
        private val hauptthread = Handler(Looper.getMainLooper())

        /** Nur im Hauptthread gelesen und geschrieben. */
        private var instanz: KiDienst? = null

        /** Führt [arbeit] aus und hält die App währenddessen auch im Hintergrund am Leben. */
        fun <T> waehrend(context: Context, arbeit: () -> T): T {
            val app = context.applicationContext
            offen.incrementAndGet()
            try {
                // Aus dem Hintergrund darf Android den Start verweigern; dann
                // läuft die Arbeit eben ohne diesen Schutz.
                runCatching { ContextCompat.startForegroundService(app, Intent(app, KiDienst::class.java)) }
                    .onFailure { Log.w(TAG, "Vordergrund-Dienst nicht gestartet: $it") }
                return arbeit()
            } finally {
                offen.decrementAndGet()
                hauptthread.post { if (offen.get() == 0) instanz?.beenden() }
            }
        }
    }
}
