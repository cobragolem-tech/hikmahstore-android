package com.cobragolem.hikmahwaqt

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat
import kotlin.math.abs
import kotlin.math.roundToInt

class AzanAlarmActivity : AppCompatActivity() {

    private var receiverRegistered = false
    private val finishedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AzanPlaybackService.ACTION_FINISHED) {
                finish()
            }
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        /* Wake screen & show cleanly over Lock Screen */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
            (getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.requestDismissKeyguard(this, null)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        volumeControlStream = AudioManager.STREAM_ALARM

        val bgTop = Color.parseColor("#071C12")
        val bgBot = Color.parseColor("#0C2F1E")
        window.statusBarColor = bgTop
        window.navigationBarColor = bgBot
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        val prayerName = intent.getStringExtra("prayer_name") ?: "Namaz"
        val prayerTime = intent.getStringExtra("prayer_time") ?: ""
        val cityName = intent.getStringExtra("city_name") ?: WaqtPrefs(this).cityName
        val rakaatText = PrayerTimeEngine.rakaatBreakdownFor(prayerName)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(bgTop, Color.parseColor("#0A2418"), bgBot)
            )
            setPadding(dp(24), dp(42), dp(24), dp(36))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        /* 1. Top Brand Row: Hikmah Waqt */
        val brandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        brandRow.addView(WaqtLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { setMargins(0, 0, dp(8), 0) }
        })
        brandRow.addView(TextView(this).apply {
            text = "Hikmah Waqt"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#A7F3D0"))
        })
        root.addView(brandRow)

        /* 2. Assalamu Alaikum Greeting */
        root.addView(TextView(this).apply {
            text = "Assalamu Alaikum"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(22), 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = cityName
            textSize = 13f
            setTextColor(Color.parseColor("#86EFAC"))
            gravity = Gravity.CENTER
        })

        /* Center Flexible Spacer + Big Prayer Display */
        val centerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        centerBox.addView(TextView(this).apply {
            text = prayerTime.ifBlank { "Azan Waqt" }
            textSize = 52f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        })

        centerBox.addView(TextView(this).apply {
            text = "$prayerName Waqt"
            textSize = 26f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#34D399"))
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(16))
        })

        /* Rakaat Breakdown Card */
        val rakaatCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = WaqtTheme.roundedBox(Color.argb(120, 16, 62, 39), dp(18).toFloat(), Color.parseColor("#22B14C"), dp(1))
            setPadding(dp(18), dp(14), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        rakaatCard.addView(TextView(this).apply {
            text = "NAMAZ KI RAKAAT"
            textSize = 11f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#A7F3D0"))
            gravity = Gravity.CENTER
        })
        rakaatCard.addView(TextView(this).apply {
            text = rakaatText
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
        centerBox.addView(rakaatCard)

        centerBox.addView(TextView(this).apply {
            text = "Volume button se Azan ki aawaz kam/zyada karein (0 par band ho jayegi)"
            textSize = 11.5f
            setTextColor(Color.parseColor("#9CA8A1"))
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })
        root.addView(centerBox)

        /* 3. Bottom Controls: DND (15 Min) + Tap/Swipe Dismiss (✕) */
        val dndBtn = TextView(this).apply {
            text = "🌙  Do Not Disturb (15 Min) & Stop"
            textSize = 14.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#052E16"))
            background = WaqtTheme.roundedBox(Color.parseColor("#34D399"), dp(26).toFloat())
            setPadding(dp(20), dp(15), dp(20), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(14)) }
            setOnClickListener {
                activateDndFor15Minutes()
                stopAzanAndFinish()
            }
        }
        root.addView(dndBtn)

        /* Dismiss Button supporting BOTH Click AND Swipe (Horizontal or Upward)! */
        val dismissWrap = FrameLayout(this).apply {
            background = WaqtTheme.roundedBox(Color.argb(180, 153, 27, 27), dp(28).toFloat(), Color.parseColor("#F87171"), dp(1))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56))
        }
        val dismissLbl = TextView(this).apply {
            text = "✕   Tap or Swipe to Stop Azan"
            textSize = 15f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        dismissWrap.addView(dismissLbl)

        var downX = 0f
        var downY = 0f
        dismissWrap.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX; downY = ev.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    v.translationX = dx * 0.65f
                    v.alpha = (1f - abs(dx) / dp(220).toFloat()).coerceIn(0.35f, 1f)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (abs(dx) > dp(65) || abs(dy) > dp(65) || (abs(dx) < dp(16) && abs(dy) < dp(16))) {
                        stopAzanAndFinish()
                    } else {
                        v.animate().translationX(0f).alpha(1f).setDuration(150L).start()
                    }
                    true
                }
                else -> false
            }
        }
        root.addView(dismissWrap)

        setContentView(root)

        val filter = IntentFilter(AzanPlaybackService.ACTION_FINISHED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(finishedReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(finishedReceiver, filter)
        }
        receiverRegistered = true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return super.onKeyDown(keyCode, event)
            val dir = if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
            am.adjustStreamVolume(AudioManager.STREAM_ALARM, dir, AudioManager.FLAG_SHOW_UI)
            val curVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
            if (curVol <= 0) {
                Toast.makeText(this, "Azan muted & stopped", Toast.LENGTH_SHORT).show()
                stopAzanAndFinish()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun activateDndFor15Minutes() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !nm.isNotificationPolicyAccessGranted) {
            Toast.makeText(this, "Allow Do Not Disturb access for Hikmah Waqt", Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            } catch (_: Exception) {}
            return
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
            }
            /* Auto-restore normal mode cleanly after 15 minutes */
            val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val restoreIntent = Intent(this, DndRestoreReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                this, 909, restoreIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val triggerAt = System.currentTimeMillis() + 15L * 60L * 1000L
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
            Toast.makeText(this, "Phone Silent / DND active for 15 minutes", Toast.LENGTH_LONG).show()
        } catch (_: Exception) {}
    }

    private fun stopAzanAndFinish() {
        AzanPlaybackService.stopAzan(this)
        finish()
    }

    override fun onDestroy() {
        if (receiverRegistered) {
            try { unregisterReceiver(finishedReceiver) } catch (_: Exception) {}
            receiverRegistered = false
        }
        super.onDestroy()
    }
}

