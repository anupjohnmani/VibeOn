package com.vibeon.player.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vibeon.player.MainActivity
import com.vibeon.player.R
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Keeps a DLNA cast alive while the phone is locked or the app is in the background.
 *
 * During a DLNA cast the TV pulls the video from the phone's own HTTP server, and the app polls the
 * TV for its position — but the phone's player is paused, so nothing marks the app as busy. Within a
 * couple of minutes of the screen going off Android cut the app's network (logged as "Destroyed live
 * tcp sockets"): the TV starved once its buffer ran out and the app, unable to reach the TV, gave up
 * on the session. As a foreground service this keeps the app's network access, and it holds a Wi-Fi
 * lock (no power-save latency) and a CPU wake lock while serving. Its notification offers "Stop".
 */
class DlnaCastService : Service() {

    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_CASTING) {
            _stopRequests.tryEmit(Unit)
            return START_NOT_STICKY
        }
        val deviceName = intent?.getStringExtra(EXTRA_DEVICE_NAME) ?: "TV"
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            buildNotification(deviceName),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            } else {
                0
            },
        )
        acquireLocks()
        // If Android kills the process the cast is gone anyway; don't resurrect an empty service.
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseLocks()
        super.onDestroy()
    }

    private fun acquireLocks() {
        if (wifiLock == null) {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wifi?.createWifiLock(mode, "vibeon:dlna-cast")
                ?.apply { setReferenceCounted(false); acquire() }
        }
        if (wakeLock == null) {
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
            wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vibeon:dlna-cast")
                ?.apply { setReferenceCounted(false); acquire(MAX_WAKE_MS) }
        }
    }

    private fun releaseLocks() {
        runCatching { wifiLock?.takeIf { it.isHeld }?.release() }
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        wifiLock = null
        wakeLock = null
    }

    private fun buildNotification(deviceName: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Casting", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while a video is playing on a TV"
                    setShowBadge(false)
                },
            )
        }
        // The launcher intent brings the existing task (and its player screen) back to the front.
        val launch = packageManager.getLaunchIntentForPackage(packageName)
            ?: Intent(this, MainActivity::class.java)
        val open = PendingIntent.getActivity(
            this, 0, launch,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, DlnaCastService::class.java).setAction(ACTION_STOP_CASTING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_cast_notification)
            .setContentTitle("Casting to $deviceName")
            .setContentText("Playing from this phone")
            .setContentIntent(open)
            .addAction(0, "Stop casting", stop)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "dlna_cast"
        private const val NOTIFICATION_ID = 0xCA57
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val ACTION_STOP_CASTING = "com.vibeon.player.STOP_DLNA_CAST"
        /** Safety net so a leaked lock can't drain the battery forever (renewed on each start). */
        private const val MAX_WAKE_MS = 4 * 60 * 60 * 1000L

        private val _stopRequests = MutableSharedFlow<Unit>(
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        /** "Stop casting" taps from the notification; the player collects these. */
        val stopRequests: SharedFlow<Unit> = _stopRequests

        /** Starts (or re-labels) the keep-alive. Call while the app is in the foreground. */
        fun start(context: Context, deviceName: String) {
            runCatching {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, DlnaCastService::class.java).putExtra(EXTRA_DEVICE_NAME, deviceName),
                )
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, DlnaCastService::class.java)) }
        }
    }
}
