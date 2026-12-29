package com.tkleisas.athina

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/** Bridge so the foreground-service notification "Stop" action can disable wake listening in the app. */
object WakeWordServiceBridge {
    @Volatile
    var onStopRequested: (() -> Unit)? = null
}

/**
 * Microphone foreground service that keeps the process alive while Athina listens for
 * its wake word in the background. The actual AudioRecord capture runs in
 * AndroidSpeechPlatform; this service owns the required persistent notification and
 * foreground-service type `microphone`.
 */
class WakeWordService : Service() {
    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Athina wake word",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shown while Athina listens for «Έλα Αθηνά»"
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            runCatching { WakeWordServiceBridge.onStopRequested?.invoke() }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        val notification = buildNotification()
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildNotification(): android.app.Notification {
        val immutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val contentIntent = launchIntent?.let { PendingIntent.getActivity(this, 12, it, PendingIntent.FLAG_UPDATE_CURRENT or immutable) }
        val stopIntent = Intent(this, WakeWordService::class.java).setAction(ACTION_STOP)
        val stopPending = PendingIntent.getService(this, 13, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or immutable)
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Athina is listening")
            .setContentText("Say «Έλα Αθηνά», then your command")
            .setStyle(NotificationCompat.BigTextStyle().bigText("Say «Έλα Αθηνά», then your command. Audio is processed locally and never stored."))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.tkleisas.athina.action.STOP_WAKE"
        private const val CHANNEL_ID = "athina_wake"
        private const val NOTIFICATION_ID = 7101

        fun start(context: Context) {
            val intent = Intent(context, WakeWordService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, WakeWordService::class.java))
        }
    }
}
