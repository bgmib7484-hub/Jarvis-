package com.jarvis.assistant.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jarvis.assistant.JarvisApp
import com.jarvis.assistant.MainActivity
import com.jarvis.assistant.R

/**
 * Foreground microphone service for wake word and active voice sessions.
 * Respects Android 12+ background start limits, Android 13+ notification permission,
 * and Android 14+ foregroundServiceType="microphone" requirements.
 */
class JarvisForegroundService : Service() {

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val app = application as? JarvisApp
                app?.controller?.stopAll(disableWakeTemporarily = true)
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                val text = intent.getStringExtra(EXTRA_STATUS_TEXT)
                    ?: getString(R.string.wake_notification_text)
                val manager = getSystemService(NotificationManager::class.java)
                manager?.notify(NOTIFICATION_ID, buildNotification(text))
                return START_STICKY
            }
            else -> {
                if (!hasMicPermission(this)) {
                    Log.w(TAG, "Cannot start microphone foreground service without RECORD_AUDIO")
                    stopSelf()
                    return START_NOT_STICKY
                }
                val text = intent?.getStringExtra(EXTRA_STATUS_TEXT)
                    ?: getString(R.string.wake_notification_text)
                val notification = buildNotification(text)
                try {
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else {
                        0
                    }
                    ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgsType)
                } catch (e: Exception) {
                    Log.e(TAG, "Foreground start blocked by OS: ${e.javaClass.simpleName}")
                    val app = application as? JarvisApp
                    app?.controller?.reportForegroundRestriction(
                        "Android blocked starting the microphone service in the background. Open Jarvis to resume."
                    )
                    stopSelf()
                    return START_NOT_STICKY
                }

                if (intent?.action == ACTION_START_WAKE) {
                    (application as? JarvisApp)?.controller?.ensureWakeListeningFromService()
                }
                return START_STICKY
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        val app = application as? JarvisApp
        app?.controller?.onForegroundServiceStopped()
        super.onDestroy()
    }

    private fun stopForegroundAndSelf() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, JarvisForegroundService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_jarvis)
            .setContentTitle(getString(R.string.wake_notification_title))
            .setContentText(contentText)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(
                0,
                getString(R.string.wake_notification_action_stop),
                stopPending
            )
            .build()
    }

    companion object {
        private const val TAG = "JarvisFgService"
        const val CHANNEL_ID = "jarvis_wake_channel"
        const val NOTIFICATION_ID = 4102

        const val ACTION_START_WAKE = "com.jarvis.assistant.action.START_WAKE"
        const val ACTION_START_LIVE = "com.jarvis.assistant.action.START_LIVE"
        const val ACTION_UPDATE = "com.jarvis.assistant.action.UPDATE"
        const val ACTION_STOP = "com.jarvis.assistant.action.STOP"
        const val EXTRA_STATUS_TEXT = "extra_status_text"

        fun ensureChannel(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.wake_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.wake_channel_description)
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(channel)
        }

        fun startForWake(context: Context): Boolean {
            if (!hasMicPermission(context)) return false
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_START_WAKE
                putExtra(EXTRA_STATUS_TEXT, context.getString(R.string.wake_notification_text))
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start wake service: ${e.javaClass.simpleName}")
                false
            }
        }

        fun startForLive(context: Context): Boolean {
            if (!hasMicPermission(context)) return false
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_START_LIVE
                putExtra(EXTRA_STATUS_TEXT, context.getString(R.string.wake_notification_listening_live))
            }
            return try {
                ContextCompat.startForegroundService(context, intent)
                true
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start live service: ${e.javaClass.simpleName}")
                false
            }
        }

        fun updateText(context: Context, text: String) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_STATUS_TEXT, text)
            }
            runCatching { context.startService(intent) }
        }

        fun stop(context: Context) {
            val intent = Intent(context, JarvisForegroundService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        fun hasMicPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }
}
