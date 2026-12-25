package com.cobragolem.hikmahwaqt

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import java.util.Calendar

object PrayerAlarmScheduler {
    const val CHANNEL_ID = "hikmah_waqt_namaz"

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Namaz Time Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Accurate offline Namaz time notifications from Hikmah Waqt"
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)
        }
    }

    fun scheduleAllForToday(context: Context) {
        ensureChannel(context)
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

    @SuppressLint("MissingPermission")
    fun showPrayerNotification(context: Context, prayerName: String, timeStr: String, cityName: String) {
        ensureChannel(context)
        val launch = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context, 0, launch,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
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

class PrayerAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val name = intent.getStringExtra("prayer_name") ?: "Namaz"
        val time = intent.getStringExtra("prayer_time") ?: ""
        val city = intent.getStringExtra("city_name") ?: ""
        val prefs = WaqtPrefs(context)

        if (prefs.azanMasterEnabled) {
            AzanPlaybackService.startAzan(context, name, time, city)
        } else {
            PrayerAlarmScheduler.showPrayerNotification(context, name, time, city)
        }

        /* Reschedule next day cleanly + refresh live notification */
        PrayerAlarmScheduler.scheduleAllForToday(context)
        LiveWaqtService.sync(context)
    }
}

class DndRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                if (nm != null && nm.isNotificationPolicyAccessGranted) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                }
            }
        } catch (_: Exception) {}
    }
}

class BootRescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        PrayerAlarmScheduler.scheduleAllForToday(context)
        LiveWaqtService.sync(context)
    }
}

