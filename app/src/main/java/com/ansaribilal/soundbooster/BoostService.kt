package com.ansaribilal.soundbooster

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the boost attached while the user is in other apps and across screen-off, and carries its
 * controls in the notification so the app never has to be opened to change the level.
 */
class BoostService : Service(), BoostEngine.Listener {

    private var receiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        BoostEngine.init(this)
        createChannel()
        startForegroundCompat(buildNotification(BoostEngine.currentState()))
        BoostEngine.enable(this)
        BoostEngine.addListener(this)
        registerSessionReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                BoostEngine.disable(this)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_LOUDER -> BoostEngine.stepGain(this, 1)
            ACTION_QUIETER -> BoostEngine.stepGain(this, -1)
            ACTION_TOGGLE -> BoostEngine.toggle(this)
            else -> BoostEngine.ensureAttached(this)
        }
        updateNotification()
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Swiped away: release the engine rather than leave an orphan holding it.
        BoostEngine.onTaskRemoved(this)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        BoostEngine.removeListener(this)
        unregisterSessionReceiver()
        BoostEngine.disable(this)
        super.onDestroy()
    }

    override fun onBoostStateChanged() {
        if (!BoostEngine.currentState().enabled) {
            stopSelf()
            return
        }
        updateNotification()
    }

    private fun registerSessionReceiver() {
        val filter = IntentFilter()
        filter.addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
        filter.addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        val created = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent == null) return
                val session = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, 0)
                if (intent.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION) {
                    BoostEngine.onSessionOpened(this@BoostService, session)
                } else {
                    BoostEngine.onSessionClosed(session)
                }
            }
        }
        receiver = created
        try {
            ContextCompat.registerReceiver(this, created, filter, ContextCompat.RECEIVER_EXPORTED)
        } catch (t: Throwable) {
            receiver = null
        }
    }

    private fun unregisterSessionReceiver() {
        val created = receiver
        receiver = null
        if (created != null) {
            try {
                unregisterReceiver(created)
            } catch (t: Throwable) {
                // Already unregistered with the process.
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(CHANNEL_ID, "Boost", NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "Shows the boost level and its controls"
            channel.setShowBadge(false)
            channel.enableVibration(false)
            channel.setSound(null, null)
            manager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            // A phone that refuses the foreground service still gets the boost while the app is open.
        }
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            manager.notify(NOTIFICATION_ID, buildNotification(BoostEngine.currentState()))
        } catch (t: Throwable) {
            // If the notification cannot be updated the service still runs.
        }
    }

    private fun buildNotification(state: BoostState): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggle = serviceIntent(2, ACTION_TOGGLE)
        val louder = serviceIntent(3, ACTION_LOUDER)
        val quieter = serviceIntent(4, ACTION_QUIETER)

        val title = if (state.enabled) {
            "Boost +" + state.gainDb + " of " + state.maxGainDb + " dB"
        } else {
            "Boost off"
        }
        val live = state.reports.filter {
            it.state == BoostEngine.ACTIVE || it.state == BoostEngine.ATTACHED
        }
        val text = when {
            !state.enabled -> "Tap the switch to boost"
            live.isNotEmpty() -> live.joinToString(" + ") { it.name }
            else -> "No route is working. Open the app to see why"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_boost)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setSilent(true)
            .setProgress(state.maxGainDb, state.gainDb.coerceIn(0, state.maxGainDb), false)
            .addAction(R.drawable.ic_power, if (state.enabled) "Off" else "On", toggle)
            .addAction(R.drawable.ic_remove, "Quieter", quieter)
            .addAction(R.drawable.ic_add, "Louder", louder)
            .build()
    }

    private fun serviceIntent(requestCode: Int, action: String): PendingIntent {
        val intent = Intent(this, BoostService::class.java).setAction(action)
        return PendingIntent.getService(
            this, requestCode, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        private const val CHANNEL_ID = "volume_booster_v2"
        private const val NOTIFICATION_ID = 41

        const val ACTION_TOGGLE = "com.ansaribilal.soundbooster.TOGGLE"
        const val ACTION_LOUDER = "com.ansaribilal.soundbooster.LOUDER"
        const val ACTION_QUIETER = "com.ansaribilal.soundbooster.QUIETER"
        const val ACTION_STOP = "com.ansaribilal.soundbooster.STOP"

        fun start(context: Context) {
            val intent = Intent(context, BoostService::class.java)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (t: Throwable) {
                try {
                    context.startService(intent)
                } catch (t2: Throwable) {
                    // Nothing more this app can do to keep itself running.
                }
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, BoostService::class.java))
            } catch (t: Throwable) {
                // Already gone.
            }
        }
    }
}
