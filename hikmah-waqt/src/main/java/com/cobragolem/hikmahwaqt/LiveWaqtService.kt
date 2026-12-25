package com.cobragolem.hikmahwaqt

import android.annotation.SuppressLint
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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Calendar

/*
 * Salatuk-style Always-On Top-Priority Live Namaz Notification:
 *  - Shows: "City | Hijri Date"
 *  - Shows: "Isha, 19:26  + 20:05" (elapsed time since Namaz started)
 *  - Automatically switches to MINUS countdown "- 59:42" when <= 1 hour remains before Namaz ends!
 *  - Action buttons: "Open Hikmah Waqt" | "Refresh"
 *  - Ticks live every 1s while screen is ON; backs off to 60s when screen is OFF (near-zero battery drain!)
 */
class LiveWaqtService : Service() {

    companion object {
        const val CHANNEL_LIVE = "hikmah_waqt_live_status"
        const val NOTIF_ID = 1001
        const val ACTION_REFRESH = "com.cobragolem.hikmahwaqt.ACTION_LIVE_REFRESH"
        const val ACTION_STOP = "com.cobragolem.hikmahwaqt.ACTION_LIVE_STOP"

        fun sync(context: Context) {
            val prefs = WaqtPrefs(context)
            if (prefs.liveNotificationEnabled) {
                start(context)
            } else {
                stop(context)
            }
        }

        fun start(context: Context) {
            val intent = Intent(context, LiveWaqtService::class.java).apply {
                action = ACTION_REFRESH
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ContextCompat.startForegroundService(context, intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {}
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, LiveWaqtService::class.java))
            } catch (_: Exception) {}
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var cachedIcon: Bitmap? = null
    private var screenReceiverRegistered = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON || intent.action == Intent.ACTION_USER_PRESENT) {
                handler.removeCallbacks(tickRunnable)
                handler.post(tickRunnable)
            }
        }
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            val prefs = WaqtPrefs(this@LiveWaqtService)
            if (!prefs.liveNotificationEnabled) {
                stopSelf()
                return
            }
            postUpdatedNotification(prefs)
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            val interactive = pm?.isInteractive ?: true
            /* 1s live smooth timer while screen is ON; 60s deep-sleep interval when screen is OFF */
            handler.postDelayed(this, if (interactive) 1000L else 60000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel()
        try {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
            screenReceiverRegistered = true
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val prefs = WaqtPrefs(this)
        if (intent?.action == ACTION_STOP || !prefs.liveNotificationEnabled) {
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification(prefs)
        startForegroundCompat(notif)

        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 1000L)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        if (screenReceiverRegistered) {
            try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
            screenReceiverRegistered = false
        }
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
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

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_LIVE,
                "Live Namaz Status (Always-On)",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Pinned live Namaz elapsed & last-hour countdown notification"
                setSound(null, null)
                enableVibration(false)
                enableLights(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun getLargeIconBitmap(): Bitmap? {
        cachedIcon?.let { return it }
        return try {
            val d = ContextCompat.getDrawable(this, R.drawable.ic_launcher_waqt) ?: return null
            val sz = 128
            val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            d.setBounds(0, 0, sz, sz)
            d.draw(c)
            cachedIcon = bmp
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun buildNotification(prefs: WaqtPrefs): Notification {
        val now = Calendar.getInstance()
        val times = PrayerTimeEngine.calculateForDate(
            now, prefs.lat, prefs.lng, prefs.fiqh, prefs.calcMethod, prefs.allOffsets()
        )
        val hijri = PrayerTimeEngine.getHijriDate(now, prefs.hijriAdjust, PrayerTimeEngine.isAfterMaghrib(now, times))
        val st = PrayerTimeEngine.getLiveStatus(now, times)

        /* Line 1 (Salatuk style): "Nalasopara  |  15 Rajab 1448" */
        val titleLine = "${prefs.cityName}  |  ${hijri.day} ${hijri.monthName} ${hijri.year}"

        /* Line 2 (Salatuk style):
         *  - If <= 1 hour (3600s) left before current Namaz ends -> MINUS countdown: "Isha, 19:26  - 45:12" (coral red)
         *  - Otherwise -> PLUS elapsed since started: "Isha, 19:26  + 20:05" (emerald/warm highlight)
         */
        val startStr = PrayerTimeEngine.formatMinutes24h(st.currentStartMin)
        val underOneHour = st.currentEndsInSec in 1L..3600L
        val timerPart = if (underOneHour) {
            "  - ${PrayerTimeEngine.formatCompactTimer(st.currentEndsInSec)}"
        } else {
            "  + ${PrayerTimeEngine.formatCompactTimer(st.elapsedSinceStartSec)}"
        }
        val basePart = "${st.currentTitle}, $startStr"

        val styledBody = SpannableStringBuilder(basePart + timerPart).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val timerCol = if (underOneHour) Color.parseColor("#F87171") else Color.parseColor("#34D399")
            setSpan(ForegroundColorSpan(timerCol), basePart.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piOpen = PendingIntent.getActivity(
            this, 10, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val refreshIntent = Intent(this, MainActivity::class.java).apply {
            action = ACTION_REFRESH
            putExtra("open_location_refresh", true)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piRefresh = PendingIntent.getActivity(
            this, 11, refreshIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_LIVE)
            .setSmallIcon(R.drawable.ic_launcher_waqt)
            .setContentTitle(titleLine)
            .setContentText(styledBody)
            .setSubText("Next: ${st.nextTitle}")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(piOpen)
            .addAction(0, "Open Hikmah Waqt", piOpen)
            .addAction(0, "Refresh Location", piRefresh)

        getLargeIconBitmap()?.let { builder.setLargeIcon(it) }
        return builder.build()
    }

    @SuppressLint("MissingPermission")
    private fun postUpdatedNotification(prefs: WaqtPrefs) {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification(prefs))
        } catch (_: Exception) {}
    }
}

