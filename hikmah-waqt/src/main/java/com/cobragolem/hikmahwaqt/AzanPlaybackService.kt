package com.cobragolem.hikmahwaqt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class AzanPlaybackService : Service() {

    companion object {
        const val CHANNEL_AZAN_ALARM = "hikmah_waqt_azan_alarm_v2"
        const val NOTIF_ID = 2002
        const val ACTION_PLAY = "com.cobragolem.hikmahwaqt.ACTION_AZAN_PLAY"
        const val ACTION_STOP = "com.cobragolem.hikmahwaqt.ACTION_AZAN_STOP"
        const val ACTION_FINISHED = "com.cobragolem.hikmahwaqt.ACTION_AZAN_FINISHED"

        @Volatile
        var isPlayingNow: Boolean = false
            private set

        fun startAzan(context: Context, prayerName: String, prayerTime: String, cityName: String) {
            val i = Intent(context, AzanPlaybackService::class.java).apply {
                action = ACTION_PLAY
                putExtra("prayer_name", prayerName)
                putExtra("prayer_time", prayerTime)
                putExtra("city_name", cityName)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, i)
                } else {
                    context.startService(i)
                }
            } catch (_: Exception) {}
        }

        fun stopAzan(context: Context) {
            try {
                context.stopService(Intent(context, AzanPlaybackService::class.java))
            } catch (_: Exception) {}
        }
    }

    private var player: MediaPlayer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAndNotifyFinished()
            return START_NOT_STICKY
        }

        val prayerName = intent?.getStringExtra("prayer_name") ?: "Namaz"
        val prayerTime = intent?.getStringExtra("prayer_time") ?: ""
        val cityName = intent?.getStringExtra("city_name") ?: WaqtPrefs(this).cityName
        val isFajr = prayerName.equals("Fajr", ignoreCase = true)

        ensureAlarmChannel()
        val fullScreenIntent = Intent(this, AzanAlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("prayer_name", prayerName)
            putExtra("prayer_time", prayerTime)
            putExtra("city_name", cityName)
        }
        val piFull = PendingIntent.getActivity(
            this, 301, fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, AzanPlaybackService::class.java).apply { action = ACTION_STOP }
        val piStop = PendingIntent.getService(
            this, 302, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, CHANNEL_AZAN_ALARM)
            .setSmallIcon(R.drawable.ic_launcher_waqt)
            .setContentTitle("$prayerName Azan — $prayerTime")
            .setContentText("Assalamu Alaikum • $cityName")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(piFull)
            .setFullScreenIntent(piFull, true)
            .addAction(0, "Stop Azan", piStop)
            .build()

        startForegroundCompat(notif)

        /* Launch Full-Screen Azan Alarm Popup immediately over lock screen / active apps */
        try {
            startActivity(fullScreenIntent)
        } catch (_: Exception) {}

        startAudio(isFajr)
        return START_NOT_STICKY
    }

    private fun startAudio(isFajr: Boolean) {
        releasePlayer()
        try {
            /* If Alarm volume is at 0 on a fresh phone, lift it to 60% so Azan is clearly audible */
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am != null) {
                val cur = am.getStreamVolume(AudioManager.STREAM_ALARM)
                val maxV = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
                if (cur <= 0 && maxV > 0) {
                    am.setStreamVolume(AudioManager.STREAM_ALARM, (maxV * 0.6f).toInt().coerceAtLeast(1), 0)
                }
            }
            val (customFile, rawId) = AzanManager.resolveAudioSource(this, isFajr)
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
            }
            when {
                customFile != null && customFile.exists() -> {
                    mp.setDataSource(customFile.absolutePath)
                }
                rawId != 0 -> {
                    val afd = resources.openRawResourceFd(rawId)
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                    afd.close()
                }
                else -> {
                    val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                        ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                    mp.setDataSource(this, fallbackUri)
                }
            }
            mp.setOnCompletionListener {
                stopAndNotifyFinished()
            }
            mp.setOnErrorListener { _, _, _ ->
                stopAndNotifyFinished()
                true
            }
            mp.prepare()
            mp.start()
            player = mp
            isPlayingNow = true
        } catch (_: Exception) {
            stopAndNotifyFinished()
        }
    }

    private fun stopAndNotifyFinished() {
        releasePlayer()
        val b = Intent(ACTION_FINISHED).setPackage(packageName)
        sendBroadcast(b)
        stopForegroundCompat()
        stopSelf()
    }

    private fun releasePlayer() {
        isPlayingNow = false
        try {
            player?.stop()
            player?.release()
        } catch (_: Exception) {}
        player = null
    }

    override fun onDestroy() {
        releasePlayer()
        val b = Intent(ACTION_FINISHED).setPackage(packageName)
        sendBroadcast(b)
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {
            try { startForeground(NOTIF_ID, notification) } catch (_: Exception) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                stopForeground(true)
            }
        } catch (_: Exception) {}
    }

    private fun ensureAlarmChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_AZAN_ALARM,
                "Full-Screen Azan Alarm",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "High-priority full-screen Azan alert"
                setSound(null, null)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
            }
            nm.createNotificationChannel(ch)
        }
    }
}

