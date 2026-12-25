package com.cobragolem.hikmahwaqt

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.util.Calendar

object PrayerAlarmScheduler {
    const val CHANNEL_ID = "hikmah_waqt_namaz"
    const val AZAN_CHANNEL_ID = "hikmah_waqt_azan_live"

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val chNotif = NotificationChannel(
                CHANNEL_ID,
                "Namaz Notifications",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Standard Namaz time alerts from Hikmah Waqt"
                enableVibration(true)
            }
            val chAzan = NotificationChannel(
                AZAN_CHANNEL_ID,
                "Azan & Alarm Playback",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Full Azan / Ringtone playback with Stop control"
                setSound(null, null) // Sound handled by MediaPlayer directly!
                enableVibration(true)
            }
            nm.createNotificationChannel(chNotif)
            nm.createNotificationChannel(chAzan)
        }
    }

    fun scheduleAllForToday(context: Context) {
        ensureChannels(context)
        val prefs = WaqtPrefs(context)
        val now = Calendar.getInstance()
        val times = PrayerTimeEngine.calculateForDate(
            now, prefs.lat, prefs.lng, prefs.fiqh, prefs.calcMethod, prefs.allOffsets()
        )
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

        val mapping = listOf(
            PrayerSlot.FAJR to times.fajrMin,
            PrayerSlot.ZUHR to times.zuhrMin,
            PrayerSlot.ASR to times.asrMin,
            PrayerSlot.MAGHRIB to times.maghribMin,
            PrayerSlot.ISHA to times.ishaMin
        )

        for ((slot, minOfDay) in mapping) {
            val intent = Intent(context, PrayerAlarmReceiver::class.java).apply {
                putExtra("prayer_key", slot.key)
                putExtra("prayer_name", slot.label)
                putExtra("prayer_time", PrayerTimeEngine.formatMinutes12h(minOfDay))
                putExtra("city_name", prefs.cityName)
            }
            val pi = PendingIntent.getBroadcast(
                context,
                200 + slot.ordinal,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            if (!prefs.isAlertEnabled(slot)) {
                am.cancel(pi)
                continue
            }

            val trigger = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, minOfDay / 60)
                set(Calendar.MINUTE, minOfDay % 60)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                if (timeInMillis <= System.currentTimeMillis() + 5000L) {
                    add(Calendar.DAY_OF_MONTH, 1)
                }
            }

            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger.timeInMillis, pi)
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger.timeInMillis, pi)
                } else {
                    am.setExact(AlarmManager.RTC_WAKEUP, trigger.timeInMillis, pi)
                }
            } catch (_: SecurityException) {
                am.set(AlarmManager.RTC_WAKEUP, trigger.timeInMillis, pi)
            }
        }
    }

    fun triggerPrayerAlert(context: Context, prayerKey: String, prayerName: String, timeStr: String, cityName: String) {
        ensureChannels(context)
        val prefs = WaqtPrefs(context)
        /* alertMode: 0 = Azan / Alarm Ringtone (Default), 1 = Notification Only */
        if (prefs.alertMode == 1) {
            showSimpleNotification(context, prayerName, timeStr, cityName)
            return
        }

        val svcIntent = Intent(context, AzanPlaybackService::class.java).apply {
            action = AzanPlaybackService.ACTION_PLAY
            putExtra("prayer_key", prayerKey)
            putExtra("prayer_name", prayerName)
            putExtra("prayer_time", timeStr)
            putExtra("city_name", cityName)
        }
        try {
            ContextCompat.startForegroundService(context, svcIntent)
        } catch (_: Exception) {
            showSimpleNotification(context, prayerName, timeStr, cityName)
        }
    }

    fun showSimpleNotification(context: Context, prayerName: String, timeStr: String, cityName: String) {
        ensureChannels(context)
        val launch = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 0, launch, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_waqt)
            .setContentTitle("$prayerName Waqt — $timeStr")
            .setContentText("Hayya 'alas-Salah • $cityName (Hikmah Waqt)")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(500 + prayerName.hashCode(), notif)
    }
}

/* Foreground Audio Service: Plays Full Custom Azan from GitHub OR Phone's Alarm/Ringtone with 1-Tap Stop! */
class AzanPlaybackService : Service() {

    companion object {
        const val ACTION_PLAY = "com.cobragolem.hikmahwaqt.ACTION_PLAY_AZAN"
        const val ACTION_STOP = "com.cobragolem.hikmahwaqt.ACTION_STOP_AZAN"
        private const val NOTIF_ID = 7786
    }

    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val autoStopFallback = Runnable { stopAndExit() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopAndExit()
            return START_NOT_STICKY
        }

        val prayerKey = intent?.getStringExtra("prayer_key") ?: "zuhr"
        val prayerName = intent?.getStringExtra("prayer_name") ?: "Namaz"
        val prayerTime = intent?.getStringExtra("prayer_time") ?: ""
        val cityName = intent?.getStringExtra("city_name") ?: ""
        val isFajr = (prayerKey == PrayerSlot.FAJR.key)

        /* Pick custom Azan file if downloaded from GitHub; fallback to normal-azan if fajr-azan empty */
        val customFile: File? = AzanAudioRepository.getLocalAzanFile(this, isFajr)
            ?: if (isFajr) AzanAudioRepository.getLocalAzanFile(this, false) else null

        val modeLabel = if (customFile != null) "Playing Azan" else "Namaz Alarm Ringtone"
        PrayerAlarmScheduler.ensureChannels(this)

        val stopIntent = Intent(this, AzanPlaybackService::class.java).apply { action = ACTION_STOP }
        val stopPi = PendingIntent.getService(
            this, 771, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this, 772, openIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(this, PrayerAlarmScheduler.AZAN_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_waqt)
            .setContentTitle("$prayerName Waqt — $prayerTime")
            .setContentText("$modeLabel • $cityName")
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setOngoing(true)
            .setContentIntent(openPi)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        startAudio(customFile)
        return START_NOT_STICKY
    }

    private fun startAudio(customFile: File?) {
        stopPlayerOnly()
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            if (customFile != null) {
                /* Play ENTIRE custom Azan audio file cleanly from start to finish! */
                mp.setDataSource(customFile.absolutePath)
                mp.isLooping = false
                mp.setOnCompletionListener { stopAndExit() }
                mp.setOnErrorListener { _, _, _ -> stopAndExit(); true }
                mp.prepare()
                mp.start()
                /* Safety cap 6 minutes in case of huge audio file */
                handler.postDelayed(autoStopFallback, 360_000L)
            } else {
                /* Default fallback: Phone's Alarm or Ringtone sound for 22 seconds (or until user taps Stop) */
                val uri: Uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                mp.setOnErrorListener { _, _, _ -> stopAndExit(); true }
                mp.prepare()
                mp.start()
                handler.postDelayed(autoStopFallback, 22_000L)
            }
            player = mp
        } catch (_: Exception) {
            stopAndExit()
        }
    }

    private fun stopPlayerOnly() {
        handler.removeCallbacks(autoStopFallback)
        try {
            player?.stop()
            player?.release()
        } catch (_: Exception) {}
        player = null
    }

    private fun stopAndExit() {
        stopPlayerOnly()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        stopPlayerOnly()
        super.onDestroy()
    }
}

class PrayerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra("prayer_key") ?: "zuhr"
        val name = intent.getStringExtra("prayer_name") ?: "Namaz"
        val time = intent.getStringExtra("prayer_time") ?: ""
        val city = intent.getStringExtra("city_name") ?: ""
        PrayerAlarmScheduler.triggerPrayerAlert(context, key, name, time, city)
        PrayerAlarmScheduler.scheduleAllForToday(context)
    }
}

class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PrayerAlarmScheduler.scheduleAllForToday(context)
    }
}

