package com.cobragolem.hikmahwaqt

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.*
import android.app.AlarmManager
import android.provider.Settings
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.*
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private companion object {
        const val APP_VERSION = "1.1.0"
        const val REPO_URL = "https://github.com/cobragolem-tech/hikmahstore-android"
        const val WEB_URL = "https://cobragolem.in"
    }

    private lateinit var prefs: WaqtPrefs
    private lateinit var outerStack: FrameLayout
    private lateinit var mainShellLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var bottomNav: LinearLayout

    private val overlayViews = mutableListOf<View>()
    private val overlayDimViews = mutableListOf<View>()
    private val overlayTags = mutableListOf<String>()
    private var backCallback: OnBackPressedCallback? = null

    private var activeTab = 0 // 0=Waqt, 1=Masjid, 2=Tasbih, 3=Qibla
    private var todayTimes: DailyPrayerTimes? = null

    /* Live Home UI refs updated every second without tearing down layout */
    private var skyView: MasjidSkyView? = null
    private var tvCurrentTitle: TextView? = null
    private var tvCurrentEnds: TextView? = null
    private var tvNextTitle: TextView? = null
    private var tvNextStarts: TextView? = null
    private var tvMakroohBanner: TextView? = null
    private var lastSkyUpdateMin = -1

    /* Tasbih state */
    private var tasbihMode = 0 // 0 = Panj Ganj-e-Qadriya, 1 = General Tasbih
    private var selectedPanjSlot: PrayerSlot? = null
    private var selectedGenIdx = 0
    private var duroodExpanded = false
    private var tvTasbihCount: TextView? = null
    private var tvTasbihTarget: TextView? = null
    private var tvTasbihTotal: TextView? = null

    /* Embedded Google Maps Masjid Tab state */
    private var masjidWebView: WebView? = null
    private var masjidLocStatusTv: TextView? = null
    private var gpsTriggeredForMasjid = false

    /* Qibla Compass Sensors */
    private var sensorManager: SensorManager? = null
    private var qiblaCompassView: QiblaCompassView? = null
    private var tvQiblaStatus: TextView? = null
    private var tvQiblaAccuracy: TextView? = null
    private var lastSmoothedAzimuth = 0f
    private var wasAlignedLast = false
    private val accelVals = FloatArray(3)
    private val magVals = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false

    private val tickerHandler = Handler(Looper.getMainLooper())
    private val tickerRunnable = object : Runnable {
        override fun run() {
            updateLiveTick()
            tickerHandler.postDelayed(this, 1000L)
        }
    }

    private val locationPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                 grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (ok) performOneShotGpsFetch()
        else Toast.makeText(this, "Location permission denied — use offline city search", Toast.LENGTH_LONG).show()
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ ->
        PrayerAlarmScheduler.scheduleAllForToday(this)
        /* Auto-sync custom GitHub Azan audio (normal-azan / fajr-azan) in background */
        Thread { AzanAudioRepository.syncFromGitHubBlocking(applicationContext) }.start()
    }

    private fun pal(): WaqtPalette = if (prefs.darkMode) WaqtTheme.DARK else WaqtTheme.LIGHT
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = WaqtPrefs(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        recalcTimes()
        PrayerAlarmScheduler.scheduleAllForToday(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }

        val cb = object : OnBackPressedCallback(false) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                overlayViews.lastOrNull()?.animate()?.cancel()
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                val top = overlayViews.lastOrNull() ?: return
                val dim = overlayDimViews.lastOrNull()
                val under = if (overlayViews.size >= 2) overlayViews[overlayViews.size - 2] else mainShellLayout
                val w = outerStack.width.coerceAtLeast(1).toFloat()
                val prog = backEvent.progress.coerceIn(0f, 1f)
                top.translationX = w * prog * 0.88f
                val sc = 1f - (prog * 0.03f)
                top.scaleX = sc; top.scaleY = sc
                under.translationX = -w * 0.18f * (1f - prog)
                dim?.alpha = 0.45f * (1f - prog)
            }

            override fun handleOnBackCancelled() {
                val top = overlayViews.lastOrNull() ?: return
                val dim = overlayDimViews.lastOrNull()
                val under = if (overlayViews.size >= 2) overlayViews[overlayViews.size - 2] else mainShellLayout
                val w = outerStack.width.coerceAtLeast(1).toFloat()
                top.animate().translationX(0f).scaleX(1f).scaleY(1f)
                    .setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
                under.animate().translationX(-w * 0.18f)
                    .setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
                dim?.animate()?.alpha(0.45f)?.setDuration(180L)?.start()
            }

            override fun handleOnBackPressed() {
                when {
                    overlayViews.isNotEmpty() -> popOverlayAnimated()
                    activeTab != 0 -> switchTab(0)
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        }
        backCallback = cb
        onBackPressedDispatcher.addCallback(this, cb)

        buildShell()
        renderActiveTab()
    }

    override fun onResume() {
        super.onResume()
        recalcTimes()
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.post(tickerRunnable)
        if (activeTab == 3) startCompassSensors()
        if (overlayTags.contains("background") || overlayTags.contains("menu")) {
            rebuildOpenOverlaysForTheme()
        }
    }

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(tickerRunnable)
        stopCompassSensors()
    }

    /* Volume Up/Down Hardware Key Counting on Tasbih Tab! */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (activeTab == 2 && overlayViews.isEmpty() && prefs.tasbihVolumeKey && event.action == KeyEvent.ACTION_DOWN) {
            if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) {
                incrementCurrentTasbih()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun recalcTimes() {
        todayTimes = PrayerTimeEngine.calculateForDate(
            Calendar.getInstance(),
            prefs.lat, prefs.lng, prefs.fiqh, prefs.calcMethod, prefs.allOffsets()
        )
    }

    private fun vibratePulse(longPulse: Boolean = false) {
        if (!prefs.tasbihVibration) return
        try {
            @Suppress("DEPRECATION")
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (longPulse) {
                    VibrationEffect.createWaveform(longArrayOf(0, 45, 70, 65), -1)
                } else {
                    VibrationEffect.createOneShot(22L, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                vib.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(if (longPulse) 80L else 22L)
            }
        } catch (_: Exception) {}
    }

    /* ==================== MAIN SHELL & PREDICTIVE BACK OVERLAY STACK ==================== */

    private fun buildShell() {
        outerStack = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        mainShellLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }
        contentContainer = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        bottomNav = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(8), dp(6), dp(8))
        }
        mainShellLayout.addView(topBar)
        mainShellLayout.addView(contentContainer)
        mainShellLayout.addView(bottomNav)
        outerStack.addView(mainShellLayout)
        setContentView(outerStack)
        rebuildChrome()
    }

    private fun syncBackCallbackEnabled() {
        backCallback?.isEnabled = (overlayViews.isNotEmpty() || activeTab != 0)
    }

    private fun applySystemBars() {
        val p = pal()
        window.statusBarColor = p.bg
        window.navigationBarColor = if (overlayViews.isEmpty()) p.navBg else p.bg
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !p.dark
        controller.isAppearanceLightNavigationBars = !p.dark
    }

    private fun rebuildChrome() {
        val p = pal()
        applySystemBars()
        mainShellLayout.setBackgroundColor(p.bg)
        topBar.setBackgroundColor(p.bg)
        bottomNav.setBackgroundColor(p.navBg)
        syncBackCallbackEnabled()

        /* Top Bar: Logo + Title | Location Pill | Sun/Moon | 3-Line Menu */
        topBar.removeAllViews()
        topBar.addView(WaqtLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        })
        topBar.addView(TextView(this).apply {
            text = "Hikmah Waqt"
            textSize = 17.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(dp(9), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })

        /* Compact Location Pill */
        val locPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surfaceElevated, dp(16).toFloat())
            setPadding(dp(9), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(7), 0) }
            setOnClickListener { pushOverlay("location", "Location") }
        }
        locPill.addView(WaqtIconView(this, WaqtIconType.PIN, p.accent).apply {
            layoutParams = LinearLayout.LayoutParams(dp(14), dp(14)).apply { setMargins(0, 0, dp(4), 0) }
        })
        locPill.addView(TextView(this).apply {
            text = prefs.cityName
            textSize = 11.5f
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(88)
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        })
        topBar.addView(locPill)

        topBar.addView(makeCircleBtn(if (prefs.darkMode) WaqtIconType.SUN else WaqtIconType.MOON, 7) {
            setDarkTheme(!prefs.darkMode)
        })
        topBar.addView(makeCircleBtn(WaqtIconType.MENU_LINES, 0) {
            pushOverlay("menu", "Menu & Settings")
        })

        /* Bottom Navigation (Waqt • Masjid • Tasbih • Qibla) */
        bottomNav.removeAllViews()
        val tabs = listOf(
            Triple(WaqtIconType.WAQT_CLOCK, "Waqt", 0),
            Triple(WaqtIconType.MASJID, "Masjid", 1),
            Triple(WaqtIconType.TASBIH, "Tasbih", 2),
            Triple(WaqtIconType.QIBLA, "Qibla", 3)
        )
        for ((iconType, label, idx) in tabs) {
            val active = (idx == activeTab)
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { switchTab(idx) }
            }
            val pill = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(58), dp(30)).apply { gravity = Gravity.CENTER_HORIZONTAL }
                background = if (active) WaqtTheme.roundedBox(p.navActivePill, dp(15).toFloat()) else null
            }
            pill.addView(WaqtIconView(
                this, iconType, if (active) p.navActiveIcon else p.navIdleIcon, filled = active
            ).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })
            val lbl = TextView(this).apply {
                text = label
                textSize = 11.5f
                includeFontPadding = false
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = 1
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) p.accent else p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(5), 0, 0) }
            }
            item.addView(pill)
            item.addView(lbl)
            bottomNav.addView(item)
        }
    }

    private fun switchTab(idx: Int) {
        if (activeTab == 1 && idx != 1) {
            destroyMasjidWebView()
        }
        activeTab = idx
        if (idx == 3) startCompassSensors() else stopCompassSensors()
        rebuildChrome()
        renderActiveTab()
        if (idx == 1) {
            /* Always request fresh GPS location whenever user opens Masjid search tab */
            requestGpsOnce(forMasjidTab = true)
        }
    }

    private fun destroyMasjidWebView() {
        try {
            masjidWebView?.stopLoading()
            masjidWebView?.destroy()
        } catch (_: Exception) {}
        masjidWebView = null
        masjidLocStatusTv = null
    }

    override fun onDestroy() {
        destroyMasjidWebView()
        super.onDestroy()
    }

    private fun setDarkTheme(enableDark: Boolean) {
        if (prefs.darkMode == enableDark) return
        prefs.darkMode = enableDark
        rebuildChrome()
        renderActiveTab()
        rebuildOpenOverlaysForTheme()
    }

    private fun buildOverlayBody(tag: String): View {
        return when (tag) {
            "menu" -> buildMenuSettingsBody()
            "fatiha" -> buildFatihaBody()
            "fiqh" -> buildFiqhSettingsBody()
            "offsets" -> buildOffsetsBody()
            "location" -> buildLocationBody()
            "azan" -> buildAzanAlertsBody()
            "background" -> buildBackgroundPermsBody()
            "appearance" -> buildAppearanceBody()
            "about" -> buildAboutBody()
            else -> View(this)
        }
    }

    private fun buildOverlayPageContainer(title: String, bodyView: View): LinearLayout {
        val p = pal()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            elevation = dp(12).toFloat()
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.bg)
            setPadding(dp(10), dp(10), dp(14), dp(10))
        }
        val backBtn = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { setMargins(0, 0, dp(8), 0) }
            setOnClickListener { popOverlayAnimated() }
        }
        backBtn.addView(WaqtIconView(this, WaqtIconType.ARROW_BACK, p.textPrimary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        })
        hdr.addView(backBtn)
        hdr.addView(TextView(this).apply {
            text = title; textSize = 18.5f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        page.addView(hdr)
        page.addView(makeDivider())
        bodyView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        page.addView(bodyView)
        return page
    }

    private fun pushOverlay(tag: String, title: String) {
        val under = overlayViews.lastOrNull() ?: mainShellLayout
        val dim = View(this).apply {
            setBackgroundColor(Color.BLACK); alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val page = buildOverlayPageContainer(title, buildOverlayBody(tag))
        page.tag = title
        val w = outerStack.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()

        page.translationX = w
        outerStack.addView(dim)
        outerStack.addView(page)
        overlayDimViews.add(dim)
        overlayViews.add(page)
        overlayTags.add(tag)
        applySystemBars()
        syncBackCallbackEnabled()

        val interp = DecelerateInterpolator(1.6f)
        page.animate().translationX(0f).setDuration(240L).setInterpolator(interp).start()
        under.animate().translationX(-w * 0.18f).setDuration(240L).setInterpolator(interp).start()
        dim.animate().alpha(0.45f).setDuration(240L).start()
    }

    private fun popOverlayAnimated() {
        val top = overlayViews.lastOrNull() ?: return
        val dim = overlayDimViews.lastOrNull()
        val under = if (overlayViews.size >= 2) overlayViews[overlayViews.size - 2] else mainShellLayout
        val w = outerStack.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()

        overlayViews.removeAt(overlayViews.lastIndex)
        if (overlayDimViews.isNotEmpty()) overlayDimViews.removeAt(overlayDimViews.lastIndex)
        if (overlayTags.isNotEmpty()) overlayTags.removeAt(overlayTags.lastIndex)
        syncBackCallbackEnabled()

        val interp = DecelerateInterpolator(1.5f)
        under.animate().translationX(0f).setDuration(210L).setInterpolator(interp).start()
        dim?.animate()?.alpha(0f)?.setDuration(210L)?.withEndAction { outerStack.removeView(dim) }?.start()
        top.animate().translationX(w).scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(interp).withEndAction {
            outerStack.removeView(top)
            applySystemBars()
            if (overlayViews.isEmpty()) {
                recalcTimes()
                rebuildChrome()
                renderActiveTab()
            } else {
                rebuildOpenOverlaysForTheme()
            }
        }.start()
    }

    private fun rebuildOpenOverlaysForTheme() {
        if (overlayTags.isEmpty()) return
        val saved = overlayTags.zip(overlayViews.map { it.tag as? String ?: "Settings" })
        val w = outerStack.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()
        for (v in overlayViews) outerStack.removeView(v)
        for (d in overlayDimViews) outerStack.removeView(d)
        overlayViews.clear(); overlayDimViews.clear(); overlayTags.clear()

        mainShellLayout.translationX = -w * 0.18f
        saved.forEachIndexed { idx, (tag, title) ->
            val d = View(this).apply {
                setBackgroundColor(Color.BLACK); alpha = 0.45f
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
                )
            }
            val pg = buildOverlayPageContainer(title, buildOverlayBody(tag))
            pg.tag = title
            if (idx < saved.lastIndex) pg.translationX = -w * 0.18f
            outerStack.addView(d); outerStack.addView(pg)
            overlayDimViews.add(d); overlayViews.add(pg); overlayTags.add(tag)
        }
        syncBackCallbackEnabled()
    }

    private fun renderActiveTab() {
        skyView = null; tvCurrentTitle = null; tvCurrentEnds = null
        tvNextTitle = null; tvNextStarts = null; tvMakroohBanner = null
        tvTasbihCount = null; tvTasbihTarget = null; tvTasbihTotal = null
        qiblaCompassView = null; tvQiblaStatus = null; tvQiblaAccuracy = null

        contentContainer.removeAllViews()
        when (activeTab) {
            0 -> contentContainer.addView(buildWaqtHomeTab())
            1 -> contentContainer.addView(buildMasjidTab())
            2 -> contentContainer.addView(buildTasbihTab())
            3 -> contentContainer.addView(buildQiblaTab())
        }
        updateLiveTick()
    }

    /* ==================== TAB 0: WAQT HOME (LIVE SKY + DUAL COUNTDOWN + ALL TIMINGS) ==================== */

    private fun buildWaqtHomeTab(): View {
        val p = pal()
        val times = todayTimes ?: return View(this)
        val now = Calendar.getInstance()
        val hijri = PrayerTimeEngine.getHijriDate(now, prefs.hijriAdjust)
        val status = PrayerTimeEngine.getLiveStatus(now, times)
        val gregStr = SimpleDateFormat("EEE, dd MMM yyyy", Locale.US).format(now.time)

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(26))
        }

        /* 1. LIVE 2.5D MASJID + GARDEN + REAL-TIME SUN/MOON HERO CARD */
        val heroFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(212)).apply {
                setMargins(0, 0, 0, dp(12))
            }
        }
        val sky = MasjidSkyView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        sky.updateSky(now.get(Calendar.HOUR_OF_DAY) * 60f + now.get(Calendar.MINUTE), times)
        skyView = sky
        heroFrame.addView(sky)

        val heroOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        /* Dual Countdown Row: Left = Current Ends In | Right = Next Namaz Starts In */
        val dualRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val curT = TextView(this).apply {
            text = "${status.currentTitle} ends in"
            textSize = 11.5f
            setTextColor(Color.parseColor("#D1FAE5"))
        }
        val curCountdown = TextView(this).apply {
            text = PrayerTimeEngine.formatCountdown(status.currentEndsInSec)
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        tvCurrentTitle = curT
        tvCurrentEnds = curCountdown
        leftCol.addView(curT)
        leftCol.addView(curCountdown)

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nxtT = TextView(this).apply {
            text = "Next: ${status.nextTitle} in"
            textSize = 11.5f
            gravity = Gravity.END
            setTextColor(Color.parseColor("#A7F3D0"))
        }
        val nxtCountdown = TextView(this).apply {
            text = PrayerTimeEngine.formatCountdown(status.nextStartsInSec)
            textSize = 21f
            gravity = Gravity.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#86EFAC"))
        }
        tvNextTitle = nxtT
        tvNextStarts = nxtCountdown
        rightCol.addView(nxtT)
        rightCol.addView(nxtCountdown)

        dualRow.addView(leftCol)
        dualRow.addView(rightCol)
        heroOverlay.addView(dualRow)

        /* Bottom Hero Info: Arabic Day Name + Hijri Date & Month (Tap -> Hijri Adjust!) + Sehri/Iftar */
        val dateBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(Color.argb(125, 10, 26, 18), dp(12).toFloat())
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { showHijriAdjustDialog() }
        }
        dateBox.addView(TextView(this).apply {
            text = "${hijri.arabicDayName} (${hijri.urduDayName}) • ${hijri.day} ${hijri.monthName} ${hijri.year} AH  ▾"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        })
        dateBox.addView(TextView(this).apply {
            text = "$gregStr  •  Sehri Ends ${PrayerTimeEngine.formatMinutes12h(times.sehriEndMin)}  •  Iftar ${PrayerTimeEngine.formatMinutes12h(times.maghribMin)}"
            textSize = 10.5f
            setTextColor(Color.parseColor("#D1FAE5"))
            setPadding(0, dp(2), 0, 0)
        })
        heroOverlay.addView(dateBox)
        heroFrame.addView(heroOverlay)
        body.addView(heroFrame)

        /* Live Makrooh Warning Banner (Only visible during the 3 Mamnu Auqat!) */
        val warnTv = TextView(this).apply {
            text = status.makroohWarning ?: ""
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.warnText)
            background = WaqtTheme.roundedBox(p.warnBg, dp(12).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            visibility = if (status.makroohWarning != null) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }
        tvMakroohBanner = warnTv
        body.addView(warnTv)

        /* 2. FIVE FARZ NAMAZ CARD (Asr Tap -> Fiqh Switcher, Bell Tap -> Alarm Toggle!) */
        body.addView(makeSectionHeading("Farz Namaz Timings  (${prefs.fiqh.label})"))
        val farzCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }

        val farzRows = listOf(
            Triple(PrayerSlot.FAJR, times.fajrMin, "Ends at Sunrise (${PrayerTimeEngine.formatMinutes12h(times.sunriseMin)})"),
            Triple(PrayerSlot.ZUHR, times.zuhrMin, "Starts after Zawal"),
            Triple(PrayerSlot.ASR, times.asrMin, "${prefs.fiqh.label} (${prefs.fiqh.shadowRule}) • Tap to change"),
            Triple(PrayerSlot.MAGHRIB, times.maghribMin, "Sunset • Iftar time"),
            Triple(PrayerSlot.ISHA, times.ishaMin, "Ends before Fajr (${PrayerTimeEngine.formatMinutes12h(times.fajrMin)})")
        )

        farzRows.forEachIndexed { i, (slot, minVal, sub) ->
            val isActive = (status.activeFarz == slot)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                if (isActive) setBackgroundColor(p.activeRowBg)
                setPadding(dp(14), dp(12), dp(10), dp(12))
                if (slot == PrayerSlot.ASR) {
                    setOnClickListener { showQuickFiqhDialog() }
                }
            }
            val left = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            left.addView(TextView(this).apply {
                text = if (isActive) "● ${slot.label}" else slot.label
                textSize = 15.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isActive) p.accent else p.textPrimary)
            })
            left.addView(TextView(this).apply {
                text = sub
                textSize = 11.5f
                setTextColor(if (slot == PrayerSlot.ASR) p.accent else p.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })

            val timeTv = TextView(this).apply {
                text = PrayerTimeEngine.formatMinutes12h(minVal)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (isActive) p.accent else p.textPrimary)
                setPadding(dp(8), 0, dp(10), 0)
            }

            val enabled = prefs.isAlertEnabled(slot)
            val bellBtn = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                background = WaqtTheme.roundedBox(if (enabled) p.navActivePill else p.surfaceElevated, dp(17).toFloat())
                setOnClickListener {
                    val nv = !prefs.isAlertEnabled(slot)
                    prefs.setAlertEnabled(slot, nv)
                    PrayerAlarmScheduler.scheduleAllForToday(this@MainActivity)
                    Toast.makeText(this@MainActivity, "${slot.label} alert ${if (nv) "ON" else "OFF"}", Toast.LENGTH_SHORT).show()
                    renderActiveTab()
                }
            }
            bellBtn.addView(WaqtIconView(
                this,
                if (enabled) WaqtIconType.BELL_ON else WaqtIconType.BELL_OFF,
                if (enabled) p.accent else p.textSecondary
            ).apply {
                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
            })

            row.addView(left)
            row.addView(timeTv)
            row.addView(bellBtn)
            farzCard.addView(row)
            if (i < farzRows.lastIndex) farzCard.addView(makeDivider())
        }
        body.addView(farzCard)

        /* 3. NAFL NAMAZ TIMINGS (Ishraq, Chasht, Awwabin, Tahajjud) */
        body.addView(makeSectionHeading("Nafl Namaz Timings"))
        val naflCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        val naflItems = listOf(
            Triple("Ishraq", "${PrayerTimeEngine.formatMinutes12h(times.ishraqMin)} – ${PrayerTimeEngine.formatMinutes12h(times.chashtMin)}", "Sunrise ke 20 min baad (2–4 Rakat)"),
            Triple("Chasht (Duha)", "${PrayerTimeEngine.formatMinutes12h(times.chashtMin)} – ${PrayerTimeEngine.formatMinutes12h(times.dahwaKubraMin)}", "Dahwa-e-Kubra se pehle tak (2–12 Rakat)"),
            Triple("Awwabin", "${PrayerTimeEngine.formatMinutes12h(times.awwabinMin)} – ${PrayerTimeEngine.formatMinutes12h(times.ishaMin)}", "Maghrib ki Sunnat ke baad (6 Rakat)"),
            Triple("Tahajjud (Last Third)", "${PrayerTimeEngine.formatMinutes12h(times.tahajjudMin)} – ${PrayerTimeEngine.formatMinutes12h(times.fajrMin)}", "Raat ka aakhiri tihayi — Subh-e-Sadiq se pehle")
        )
        naflItems.forEachIndexed { i, (t, rangeStr, sub) ->
            naflCard.addView(makeInfoTimeRow(t, sub, rangeStr, isWarn = false))
            if (i < naflItems.lastIndex) naflCard.addView(makeDivider())
        }
        body.addView(naflCard)

        /* 4. 3 MAMNU / MAKROOH-E-TAHRIMI AUQAT (NAMAZ NA PADHEIN) */
        body.addView(makeSectionHeading("Mamnu (Makrooh) Auqat — Namaz Na Padhein"))
        val makCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        val makItems = listOf(
            Triple("Tulu-e-Aftab (Sunrise)", "${PrayerTimeEngine.formatMinutes12h(times.sunriseMin)} – ${PrayerTimeEngine.formatMinutes12h(times.ishraqMin)}", "Suraj nikalte waqt 20 min koi Namaz/Sajda jaiz nahi"),
            Triple("Zawal / Istiwa", "${PrayerTimeEngine.formatMinutes12h(times.zawalStartMin)} – ${PrayerTimeEngine.formatMinutes12h(times.zuhrMin)}", "Suraj sar ke theek upar hone par Namaz mana hai"),
            Triple("Ghurub-e-Aftab (Sunset)", "${PrayerTimeEngine.formatMinutes12h(times.ghurubWarnMin)} – ${PrayerTimeEngine.formatMinutes12h(times.maghribMin)}", "Sirf usi din ki Asr Farz padh sakte hain (bila uzr Makrooh)")
        )
        makItems.forEachIndexed { i, (t, rangeStr, sub) ->
            makCard.addView(makeInfoTimeRow(t, sub, rangeStr, isWarn = true))
            if (i < makItems.lastIndex) makCard.addView(makeDivider())
        }
        body.addView(makCard)

        scroll.addView(body)
        return scroll
    }

    private fun makeInfoTimeRow(title: String, sub: String, timeRange: String, isWarn: Boolean): LinearLayout {
        val p = pal()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(11), dp(14), dp(11))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (isWarn) p.warnText else p.textPrimary)
        })
        col.addView(TextView(this).apply {
            text = sub
            textSize = 11f
            setTextColor(p.textSecondary)
            setPadding(0, dp(2), dp(8), 0)
        })
        val tTv = TextView(this).apply {
            text = timeRange
            textSize = 11.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (isWarn) p.warnText else p.accent)
            gravity = Gravity.END
        }
        row.addView(col)
        row.addView(tTv)
        return row
    }

    private fun updateLiveTick() {
        val times = todayTimes ?: return
        val now = Calendar.getInstance()
        val st = PrayerTimeEngine.getLiveStatus(now, times)
        tvCurrentTitle?.text = "${st.currentTitle} ends in"
        tvCurrentEnds?.text = PrayerTimeEngine.formatCountdown(st.currentEndsInSec)
        tvNextTitle?.text = "Next: ${st.nextTitle} in"
        tvNextStarts?.text = PrayerTimeEngine.formatCountdown(st.nextStartsInSec)
        tvMakroohBanner?.let {
            if (st.makroohWarning != null) {
                it.text = st.makroohWarning
                it.visibility = View.VISIBLE
            } else {
                it.visibility = View.GONE
            }
        }
        val minNow = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        if (minNow != lastSkyUpdateMin) {
            lastSkyUpdateMin = minNow
            skyView?.updateSky(minNow.toFloat(), times)
        }
    }

    /* ==================== TAB 1: EMBEDDED GOOGLE MAPS SUNNI MASJID FINDER ==================== */

    private fun buildSunniMapsSearchUrl(): String {
        return String.format(
            Locale.US,
            "https://www.google.com/maps/search/Sunni+Masjid/@%.6f,%.6f,15z",
            prefs.lat, prefs.lng
        )
    }

    private fun reloadMasjidWebViewIfOpen() {
        val wv = masjidWebView ?: return
        masjidLocStatusTv?.text = "Live Google Maps • ${prefs.cityName}"
        wv.loadUrl(buildSunniMapsSearchUrl())
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun buildMasjidTab(): View {
        val p = pal()
        destroyMasjidWebView()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        /* Compact Top Control Bar above Embedded Google Maps */
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(p.surface)
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        infoCol.addView(TextView(this).apply {
            text = "Nearby Sunni Masjids"
            textSize = 14.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        val stTv = TextView(this).apply {
            text = "Live Google Maps • ${prefs.cityName}"
            textSize = 11f; setTextColor(p.accent)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        masjidLocStatusTv = stTv
        infoCol.addView(stTv)

        val btnGps = makeActionPill("GPS", filled = false) {
            requestGpsOnce(forMasjidTab = true)
        }
        val btnFull = makeActionPill("Open App", filled = true) {
            openMapQuery(
                "geo:${prefs.lat},${prefs.lng}?q=" + Uri.encode("Sunni Masjid"),
                buildSunniMapsSearchUrl()
            )
        }

        bar.addView(infoCol)
        bar.addView(btnGps)
        bar.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(6), 1) })
        bar.addView(btnFull)
        root.addView(bar)
        root.addView(makeDivider())

        /* Embedded Google Maps WebView Container + Progress Bar */
        val mapFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(3), Gravity.TOP)
        }

        val webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.setGeolocationEnabled(true)
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = false
            settings.userAgentString = settings.userAgentString.replace("; wv", "")

            webChromeClient = object : WebChromeClient() {
                override fun onGeolocationPermissionsShowPrompt(
                    origin: String?,
                    callback: GeolocationPermissions.Callback?
                ) {
                    callback?.invoke(origin, true, false)
                }

                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    progBar.progress = newProgress
                    progBar.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }
            }

            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val url = request?.url?.toString() ?: return false
                    if (url.startsWith("http://") || url.startsWith("https://")) {
                        return false // Keep Google Maps browsing right inside the app!
                    }
                    /* Handle intent://, geo:, tel: links gracefully */
                    try {
                        if (url.startsWith("intent://")) {
                            val parsed = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
                            val fallback = parsed.getStringExtra("browser_fallback_url")
                            try {
                                startActivity(parsed)
                            } catch (_: Exception) {
                                if (!fallback.isNullOrBlank()) view?.loadUrl(fallback)
                            }
                        } else {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        }
                    } catch (_: Exception) {}
                    return true
                }
            }
        }

        masjidWebView = webView
        mapFrame.addView(webView)
        mapFrame.addView(progBar)
        root.addView(mapFrame)

        webView.loadUrl(buildSunniMapsSearchUrl())
        return root
    }

    /* ==================== TAB 2: TASBIH (PANJ GANJ-E-QADRIYA + GENERAL + FATIHA SHORTCUT) ==================== */

    private fun currentTasbihIdAndTarget(): Pair<String, Int> {
        return if (tasbihMode == 0) {
            val slot = resolveActivePanjSlot()
            "panj_${slot.key}" to 100
        } else {
            val g = WaqtData.GENERAL_ZIKR[selectedGenIdx]
            "gen_$selectedGenIdx" to g.target
        }
    }

    private fun resolveActivePanjSlot(): PrayerSlot {
        selectedPanjSlot?.let { return it }
        val t = todayTimes ?: return PrayerSlot.FAJR
        return PrayerTimeEngine.getLiveStatus(Calendar.getInstance(), t).activeWazifaSlot
    }

    private fun incrementCurrentTasbih() {
        val (id, target) = currentTasbihIdAndTarget()
        val next = prefs.getTasbihCount(id) + 1
        prefs.setTasbihCount(id, next)
        prefs.totalTasbihLifetime = prefs.totalTasbihLifetime + 1

        if (next == target) {
            vibratePulse(longPulse = true)
            Toast.makeText(this, "MashaAllah! $target complete — Aakhir mein 11 baar Durood-e-Ghausia padhein", Toast.LENGTH_LONG).show()
        } else {
            vibratePulse(longPulse = false)
        }
        tvTasbihCount?.text = next.toString()
        tvTasbihTarget?.text = "$next / $target"
        tvTasbihTotal?.text = "Total Zikr: ${prefs.totalTasbihLifetime}"
    }

    private fun buildTasbihTab(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(26))
        }

        /* 1. Mode Switch: Panj Ganj-e-Qadriya | General Tasbih */
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = WaqtTheme.roundedBox(p.surfaceElevated, dp(14).toFloat())
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        fun makeSeg(label: String, modeVal: Int): TextView {
            val act = (tasbihMode == modeVal)
            return TextView(this).apply {
                text = label; textSize = 12.5f; includeFontPadding = false
                gravity = Gravity.CENTER
                setTypeface(null, if (act) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (act) p.primaryBtnText else p.textSecondary)
                background = if (act) WaqtTheme.roundedBox(p.primaryBtnBg, dp(11).toFloat()) else null
                setPadding(dp(8), dp(9), dp(8), dp(9))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { tasbihMode = modeVal; renderActiveTab() }
            }
        }
        modeRow.addView(makeSeg("Panj Ganj-e-Qadriya", 0))
        modeRow.addView(makeSeg("General Tasbih", 1))
        body.addView(modeRow)

        /* 2. Awwal o Aakhir Durood-e-Ghausia Banner (Tap to read full Arabic + Hinglish) */
        if (tasbihMode == 0) {
            val durCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = WaqtTheme.roundedBox(p.activeRowBg, dp(14).toFloat(), p.accent, dp(1))
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(10), 0, dp(8)) }
                setOnClickListener { duroodExpanded = !duroodExpanded; renderActiveTab() }
            }
            durCard.addView(TextView(this).apply {
                text = "✦ Awwal o Aakhir 11× Durood-e-Ghausia padhein  ${if (duroodExpanded) "▴" else "▾"}"
                textSize = 12.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
            })
            if (duroodExpanded) {
                durCard.addView(TextView(this).apply {
                    text = WaqtData.DUROOD_GHAUSIA_ARABIC
                    textSize = 17f; setTextColor(p.textPrimary); gravity = Gravity.END
                    setPadding(0, dp(8), 0, dp(6))
                })
                durCard.addView(TextView(this).apply {
                    text = WaqtData.DUROOD_GHAUSIA_ROMAN
                    textSize = 12f; setTextColor(p.textSecondary)
                })
            }
            body.addView(durCard)

            /* 5 Prayer Chips (Auto-highlighted for current Namaz!) */
            val activeSlot = resolveActivePanjSlot()
            val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(2), 0, dp(8))
            }
            for (w in WaqtData.PANJ_GANJ) {
                val sel = (w.slot == activeSlot)
                chipRow.addView(TextView(this).apply {
                    text = w.slot.label
                    textSize = 12.5f; includeFontPadding = false
                    setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (sel) p.primaryBtnText else p.textPrimary)
                    background = WaqtTheme.roundedBox(
                        if (sel) p.primaryBtnBg else p.surface, dp(16).toFloat(),
                        if (sel) 0 else p.outlineStroke, if (sel) 0 else dp(1)
                    )
                    setPadding(dp(14), dp(7), dp(14), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, dp(7), 0) }
                    setOnClickListener { selectedPanjSlot = w.slot; renderActiveTab() }
                })
            }
            chipScroll.addView(chipRow)
            body.addView(chipScroll)
        } else {
            val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(10), 0, dp(8))
            }
            WaqtData.GENERAL_ZIKR.forEachIndexed { i, z ->
                val sel = (i == selectedGenIdx)
                chipRow.addView(TextView(this).apply {
                    text = "${z.title} (${z.target})"
                    textSize = 12f; includeFontPadding = false
                    setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (sel) p.primaryBtnText else p.textPrimary)
                    background = WaqtTheme.roundedBox(
                        if (sel) p.primaryBtnBg else p.surface, dp(16).toFloat(),
                        if (sel) 0 else p.outlineStroke, if (sel) 0 else dp(1)
                    )
                    setPadding(dp(13), dp(7), dp(13), dp(7))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, dp(7), 0) }
                    setOnClickListener { selectedGenIdx = i; renderActiveTab() }
                })
            }
            chipScroll.addView(chipRow)
            body.addView(chipScroll)
        }

        /* 3. Active Wazifa / Zikr Card + Huge Tactile Counter Button */
        val (curId, target) = currentTasbihIdAndTarget()
        val curCount = prefs.getTasbihCount(curId)

        val arabicText: String
        val titleText: String
        val meaningText: String
        if (tasbihMode == 0) {
            val w = WaqtData.PANJ_GANJ.first { it.slot == resolveActivePanjSlot() }
            arabicText = w.arabic; titleText = w.translit; meaningText = w.meaning
        } else {
            val g = WaqtData.GENERAL_ZIKR[selectedGenIdx]
            arabicText = g.arabic; titleText = g.title; meaningText = "Target: ${g.target} martaba"
        }

        val counterCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = WaqtTheme.roundedBox(p.surface, dp(20).toFloat(), p.divider, dp(1))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        counterCard.addView(TextView(this).apply {
            text = arabicText
            textSize = if (arabicText.length > 40) 17f else 28f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accent)
            gravity = Gravity.CENTER
        })
        counterCard.addView(TextView(this).apply {
            text = titleText
            textSize = 16.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(2))
        })
        counterCard.addView(TextView(this).apply {
            text = meaningText
            textSize = 12f; setTextColor(p.textSecondary); gravity = Gravity.CENTER
        })

        /* Big Tap Circle */
        val tapCircle = FrameLayout(this).apply {
            background = WaqtTheme.roundedBox(p.activeRowBg, dp(82).toFloat(), p.accent, dp(3))
            layoutParams = LinearLayout.LayoutParams(dp(164), dp(164)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, dp(18), 0, dp(14))
            }
            setOnClickListener { incrementCurrentTasbih() }
        }
        val innerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
        }
        val cntTv = TextView(this).apply {
            text = curCount.toString()
            textSize = 44f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            gravity = Gravity.CENTER
        }
        val tgtTv = TextView(this).apply {
            text = "$curCount / $target"
            textSize = 13f; setTextColor(p.accent); gravity = Gravity.CENTER
        }
        tvTasbihCount = cntTv
        tvTasbihTarget = tgtTv
        innerCol.addView(cntTv)
        innerCol.addView(tgtTv)
        tapCircle.addView(innerCol)
        counterCard.addView(tapCircle)

        val ctlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val totTv = TextView(this).apply {
            text = "Total Zikr: ${prefs.totalTasbihLifetime}"
            textSize = 12f; setTextColor(p.textSecondary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvTasbihTotal = totTv
        ctlRow.addView(totTv)
        ctlRow.addView(makeActionPill("Reset", filled = false) {
            prefs.setTasbihCount(curId, 0)
            renderActiveTab()
        })
        counterCard.addView(ctlRow)

        counterCard.addView(TextView(this).apply {
            text = "Tip: Phone ke Volume Up/Down buttons se bhi count kar sakte hain."
            textSize = 11f; setTextColor(p.textSecondary); gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        body.addView(counterCard)

        /* 4. Quick Shortcut Card -> Fatiha ka Tareeqa */
        val fatihaCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
            setOnClickListener { pushOverlay("fatiha", "Fatiha ka Tareeqa") }
        }
        fatihaCard.addView(WaqtIconView(this, WaqtIconType.FATIHA_BOOK, p.accent).apply {
            layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(0, 0, dp(12), 0) }
        })
        val fCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        fCol.addView(TextView(this).apply {
            text = "Fatiha ka Tareeqa (Easy Guide)"
            textSize = 14.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        fCol.addView(TextView(this).apply {
            text = "Minimal step-by-step Isaal-e-Sawab (Arabic + Hinglish)"
            textSize = 11.5f; setTextColor(p.textSecondary)
        })
        fatihaCard.addView(fCol)
        fatihaCard.addView(WaqtIconView(this, WaqtIconType.CHEVRON_RIGHT, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        })
        body.addView(fatihaCard)

        scroll.addView(body)
        return scroll
    }

    /* ==================== TAB 3: LIVE MAGNETIC QIBLA COMPASS ==================== */

    private fun startCompassSensors() {
        val sm = sensorManager ?: return
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rot != null) {
            sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_UI)
        } else {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
            sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
    }

    private fun stopCompassSensors() {
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (activeTab != 3) return
        var azDeg: Float? = null
        if (event.sensor.type == Sensor.TYPE_ROTATION_VECTOR) {
            val rMat = FloatArray(9)
            val ori = FloatArray(3)
            SensorManager.getRotationMatrixFromVector(rMat, event.values)
            SensorManager.getOrientation(rMat, ori)
            azDeg = ((Math.toDegrees(ori[0].toDouble()) + 360.0) % 360.0).toFloat()
        } else if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            System.arraycopy(event.values, 0, accelVals, 0, 3); hasAccel = true
        } else if (event.sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
            System.arraycopy(event.values, 0, magVals, 0, 3); hasMag = true
        }

        if (azDeg == null && hasAccel && hasMag) {
            val rMat = FloatArray(9); val ori = FloatArray(3)
            if (SensorManager.getRotationMatrix(rMat, null, accelVals, magVals)) {
                SensorManager.getOrientation(rMat, ori)
                azDeg = ((Math.toDegrees(ori[0].toDouble()) + 360.0) % 360.0).toFloat()
            }
        }

        if (azDeg != null) {
            var delta = azDeg - lastSmoothedAzimuth
            if (delta > 180f) delta -= 360f
            if (delta < -180f) delta += 360f
            lastSmoothedAzimuth = (lastSmoothedAzimuth + delta * 0.22f + 360f) % 360f

            val qb = PrayerTimeEngine.qiblaBearingDegrees(prefs.lat, prefs.lng).toFloat()
            qiblaCompassView?.updateHeading(lastSmoothedAzimuth, qb, prefs.darkMode)
            val aligned = qiblaCompassView?.isAligned() == true
            if (aligned && !wasAlignedLast) vibratePulse(longPulse = false)
            wasAlignedLast = aligned

            val diff = qiblaCompassView?.angleDiffToQibla()?.roundToInt() ?: 0
            tvQiblaStatus?.text = if (aligned) {
                "✓ Qibla Aligned — Kaaba Sharif"
            } else if (diff > 0) {
                "Turn Right ${abs(diff)}°"
            } else {
                "Turn Left ${abs(diff)}°"
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (activeTab != 3) return
        val txt = when (accuracy) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> "Sensor Accuracy: High ✓"
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> "Sensor Accuracy: Medium"
            else -> "Low Accuracy — Phone ko Figure-8 (∞) mein ghumayein"
        }
        tvQiblaAccuracy?.text = txt
    }

    private fun buildQiblaTab(): View {
        val p = pal()
        val qb = PrayerTimeEngine.qiblaBearingDegrees(prefs.lat, prefs.lng)
        val distKm = PrayerTimeEngine.distanceToKaabaKm(prefs.lat, prefs.lng)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(14), dp(16), dp(24))
        }

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        infoCard.addView(TextView(this).apply {
            text = "${prefs.cityName}  •  Qibla ${qb.roundToInt()}°"
            textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        infoCard.addView(TextView(this).apply {
            text = "Distance to Kaaba Sharif: $distKm km"
            textSize = 12f; setTextColor(p.textSecondary); setPadding(0, dp(2), 0, 0)
        })
        body.addView(infoCard)

        val compass = QiblaCompassView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(280), dp(280)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, dp(22), 0, dp(14))
            }
        }
        compass.updateHeading(lastSmoothedAzimuth, qb.toFloat(), prefs.darkMode)
        qiblaCompassView = compass
        body.addView(compass)

        val stTv = TextView(this).apply {
            text = "Phone ko flat pakdein aur Green Arrow ko top mark se milayein"
            textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
            gravity = Gravity.CENTER
        }
        tvQiblaStatus = stTv
        body.addView(stTv)

        val accTv = TextView(this).apply {
            text = "Magnetic Compass Active (100% Offline)"
            textSize = 12f; setTextColor(p.textSecondary); gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, 0)
        }
        tvQiblaAccuracy = accTv
        body.addView(accTv)

        startCompassSensors()
        return body
    }

    /* ==================== OVERLAY SCREENS (PREDICTIVE BACK ANIMATED!) ==================== */

    private fun isBatteryUnrestricted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    private fun canScheduleExact(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    private fun hasNotificationPerm(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }

    private fun buildMenuSettingsBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(26))
        }

        /* Highlighted Fatiha ka Tareeqa Card */
        val fatihaGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.activeRowBg, dp(16).toFloat(), p.accent, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(14)) }
        }
        fatihaGroup.addView(makeSettingsRow(
            "Fatiha ka Tareeqa",
            "Minimal & easy Isaal-e-Sawab guide (Arabic + Hinglish)"
        ) { pushOverlay("fatiha", "Fatiha ka Tareeqa") })
        body.addView(fatihaGroup)

        val azStatus = AzanAudioRepository.getCachedStatus(this)
        val azSummary = when {
            prefs.alertMode == 1 -> "Notification only (no long ringtone)"
            azStatus.normalFileName != null || azStatus.fajrFileName != null -> "Custom GitHub Azan ready (Offline)"
            else -> "Default Alarm / Ringtone (Auto-detects GitHub Azan)"
        }
        val bgOk = isBatteryUnrestricted() && canScheduleExact() && hasNotificationPerm()
        val bgSummary = if (bgOk) "✓ Unrestricted Battery & Exact Alarms Active"
                        else "Action needed: Allow Unrestricted Battery for reliable Azan"

        val grp = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        grp.addView(makeSettingsRow(
            "Azan & Alerts",
            azSummary
        ) { pushOverlay("azan", "Azan & Alerts") })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "Background & Battery Permissions",
            bgSummary
        ) { pushOverlay("background", "Background & Battery") })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "Fiqh & Calculation",
            "${prefs.fiqh.label} • ${prefs.calcMethod.shortLabel}"
        ) { pushOverlay("fiqh", "Fiqh & Calculation") })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "Manual Time Adjustments",
            "Local masjid ke hisaab se ±10 min adjust karein"
        ) { pushOverlay("offsets", "Manual Adjustments") })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "Location & City",
            "${prefs.cityName} (${String.format(Locale.US, "%.2f, %.2f", prefs.lat, prefs.lng)})"
        ) { pushOverlay("location", "Location") })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "Appearance",
            if (prefs.darkMode) "Dark Mode ON" else "Light Mode ON"
        ) { pushOverlay("appearance", "Appearance") })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "About Hikmah Waqt",
            "v$APP_VERSION • Hikma Foundation • Cobra Golem Tech"
        ) { pushOverlay("about", "About Hikmah Waqt") })

        body.addView(grp)
        scroll.addView(body)
        return scroll
    }

    private fun buildAzanAlertsBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(26))
        }

        body.addView(makeSectionHeading("Namaz Alert Mode"))
        val modeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        val modes = listOf(
            "Azan / Phone Alarm Ringtone" to "GitHub par audio drop hone par poora Azan bajega; warna phone ka alarm/ringtone bajega",
            "Notification Only" to "Sirf normal notification sound aayega (koi lamba Azan ya alarm ring nahi)"
        )
        modes.forEachIndexed { idx, (t, sub) ->
            val sel = (prefs.alertMode == idx)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (sel) setBackgroundColor(p.activeRowBg)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                setOnClickListener {
                    prefs.alertMode = idx
                    rebuildOpenOverlaysForTheme()
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = t; textSize = 14.5f; setTypeface(null, Typeface.BOLD)
                setTextColor(if (sel) p.accent else p.textPrimary)
            })
            col.addView(TextView(this).apply {
                text = sub; textSize = 11.5f; setTextColor(p.textSecondary); setPadding(0, dp(2), dp(8), 0)
            })
            row.addView(col)
            if (sel) {
                row.addView(TextView(this).apply {
                    text = "✓"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                })
            }
            modeCard.addView(row)
            if (idx == 0) modeCard.addView(makeDivider())
        }
        body.addView(modeCard)

        /* GitHub Azan Audio Status Card */
        val st = AzanAudioRepository.getCachedStatus(this)
        body.addView(makeSectionHeading("GitHub Azan Audio (Auto-Fetch)"))
        val gitCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        gitCard.addView(TextView(this).apply {
            text = "Normal Azan (Zuhr, Asr, Maghrib, Isha):"
            textSize = 12f; setTextColor(p.textSecondary)
        })
        gitCard.addView(TextView(this).apply {
            text = st.normalFileName ?: "None uploaded — using Phone Alarm Ringtone"
            textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setTextColor(if (st.normalFileName != null) p.accent else p.textPrimary)
            setPadding(0, dp(2), 0, dp(10))
        })
        gitCard.addView(TextView(this).apply {
            text = "Fajr Azan:"
            textSize = 12f; setTextColor(p.textSecondary)
        })
        gitCard.addView(TextView(this).apply {
            text = st.fajrFileName ?: "None uploaded — using Normal Azan / Ringtone"
            textSize = 13.5f; setTypeface(null, Typeface.BOLD)
            setTextColor(if (st.fajrFileName != null) p.accent else p.textPrimary)
            setPadding(0, dp(2), 0, dp(12))
        })

        gitCard.addView(makeActionPill("Sync Azan Audio from GitHub", filled = true) {
            Toast.makeText(this, "Checking GitHub azan-sound folders...", Toast.LENGTH_SHORT).show()
            Thread {
                val updated = AzanAudioRepository.syncFromGitHubBlocking(applicationContext)
                runOnUiThread {
                    val foundCount = listOfNotNull(updated.normalFileName, updated.fajrFileName).size
                    val msg = if (foundCount > 0) "Synced $foundCount Azan audio file(s) offline!"
                              else "Folders empty — Phone Alarm Ringtone active"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    rebuildOpenOverlaysForTheme()
                }
            }.start()
        })
        body.addView(gitCard)

        /* Test & Stop Controls */
        body.addView(makeSectionHeading("Test Playback"))
        val testRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val bTestNorm = makeActionPill("Test Azan / Ring", filled = false) {
            PrayerAlarmScheduler.triggerPrayerAlert(this, "zuhr", "Zuhr (Test)", "Now", prefs.cityName)
        }.apply { layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f) }
        val bTestFajr = makeActionPill("Test Fajr", filled = false) {
            PrayerAlarmScheduler.triggerPrayerAlert(this, "fajr", "Fajr (Test)", "Now", prefs.cityName)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(8), 0, dp(8), 0)
            }
        }
        val bStop = makeActionPill("Stop", filled = true) {
            startService(Intent(this, AzanPlaybackService::class.java).apply {
                action = AzanPlaybackService.ACTION_STOP
            })
        }
        testRow.addView(bTestNorm)
        testRow.addView(bTestFajr)
        testRow.addView(bStop)
        body.addView(testRow)

        scroll.addView(body)
        return scroll
    }

    @SuppressLint("BatteryLife")
    private fun buildBackgroundPermsBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(26))
        }

        body.addView(TextView(this).apply {
            text = "Namaz ka waqt hone par phone band screen mein bhi bilkul time par Azan aur notification bajne ke liye neeche diye gaye 3 permissions allow karein:"
            textSize = 12.5f; setTextColor(p.textSecondary); setPadding(dp(4), 0, dp(4), dp(12))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }

        val batOk = isBatteryUnrestricted()
        card.addView(makeSettingsRow(
            "1. Battery Unrestricted (Background Run)",
            if (batOk) "✓ Allowed — App background mein bina ruke chalega"
            else "Restricted — Tap karke 'Allow / Unrestricted' karein"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                try {
                    val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(i)
                } catch (_: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                    } catch (_: Exception) {}
                }
            }
        })
        card.addView(makeDivider())

        val alarmOk = canScheduleExact()
        card.addView(makeSettingsRow(
            "2. Exact Namaz Alarms",
            if (alarmOk) "✓ Allowed — Exact minute par Namaz alarm bajega"
            else "Not allowed — Tap karke 'Alarms & reminders' ON karein"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    val i = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:$packageName")
                    }
                    startActivity(i)
                } catch (_: Exception) {}
            }
        })
        card.addView(makeDivider())

        val notifOk = hasNotificationPerm()
        card.addView(makeSettingsRow(
            "3. Notifications Permission",
            if (notifOk) "✓ Allowed — Namaz alerts aur Stop button dikhega"
            else "Off — Tap karke Notifications allow karein"
        ) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifOk) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                try {
                    val i = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
                    }
                    startActivity(i)
                } catch (_: Exception) {}
            }
        })
        card.addView(makeDivider())

        card.addView(makeSettingsRow(
            "4. App Battery & Background Info (Samsung / OneUI)",
            "Agar Samsung phone hai to Battery → 'Unrestricted' select karein"
        ) {
            try {
                val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(i)
            } catch (_: Exception) {}
        })

        body.addView(card)
        scroll.addView(body)
        return scroll
    }

    private fun buildFatihaBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(28))
        }

        body.addView(TextView(this).apply {
            text = "Aasan aur Mukhtasar Fatiha ka Tareeqa — har insaan ke liye."
            textSize = 13f; setTextColor(p.textSecondary); setPadding(dp(4), 0, dp(4), dp(10))
        })

        for (step in WaqtData.FATIHA_STEPS) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
                setPadding(dp(16), dp(14), dp(16), dp(14))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(10)) }
            }
            card.addView(TextView(this).apply {
                text = "STEP ${step.stepNo}  •  ${step.title}"
                textSize = 13.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
            })
            if (step.arabic.isNotBlank()) {
                card.addView(TextView(this).apply {
                    text = step.arabic
                    textSize = 19f
                    setTextColor(p.textPrimary)
                    gravity = Gravity.END
                    setLineSpacing(dp(6).toFloat(), 1f)
                    setPadding(0, dp(10), 0, dp(8))
                })
            }
            card.addView(TextView(this).apply {
                text = step.romanHindi
                textSize = 13.5f; setTextColor(p.textPrimary)
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, dp(4), 0, dp(6))
            })
            card.addView(TextView(this).apply {
                text = step.note
                textSize = 11.5f; setTextColor(p.textSecondary)
            })
            body.addView(card)
        }

        scroll.addView(body)
        return scroll
    }

    private fun buildFiqhSettingsBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(26))
        }

        body.addView(makeSectionHeading("Fiqh / Mazhab (Asr Calculation)"))
        val fCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        FiqhMazhab.values().forEachIndexed { i, fm ->
            val sel = (prefs.fiqh == fm)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (sel) setBackgroundColor(p.activeRowBg)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                setOnClickListener {
                    prefs.fiqh = fm
                    recalcTimes()
                    PrayerAlarmScheduler.scheduleAllForToday(this@MainActivity)
                    rebuildOpenOverlaysForTheme()
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = fm.label; textSize = 15f; setTypeface(null, Typeface.BOLD)
                setTextColor(if (sel) p.accent else p.textPrimary)
            })
            col.addView(TextView(this).apply {
                text = fm.shadowRule; textSize = 12f; setTextColor(p.textSecondary)
            })
            row.addView(col)
            if (sel) {
                row.addView(TextView(this).apply {
                    text = "✓"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                })
            }
            fCard.addView(row)
            if (i < FiqhMazhab.values().lastIndex) fCard.addView(makeDivider())
        }
        body.addView(fCard)

        body.addView(makeSectionHeading("Calculation Method (Fajr / Isha Angles)"))
        val mCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        CalcMethod.values().forEachIndexed { i, cm ->
            val sel = (prefs.calcMethod == cm)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (sel) setBackgroundColor(p.activeRowBg)
                setPadding(dp(16), dp(13), dp(16), dp(13))
                setOnClickListener {
                    prefs.calcMethod = cm
                    recalcTimes()
                    PrayerAlarmScheduler.scheduleAllForToday(this@MainActivity)
                    rebuildOpenOverlaysForTheme()
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = cm.label; textSize = 14f; setTypeface(null, Typeface.BOLD)
                setTextColor(if (sel) p.accent else p.textPrimary)
            })
            col.addView(TextView(this).apply {
                text = cm.shortLabel; textSize = 12f; setTextColor(p.textSecondary)
            })
            row.addView(col)
            if (sel) {
                row.addView(TextView(this).apply {
                    text = "✓"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                })
            }
            mCard.addView(row)
            if (i < CalcMethod.values().lastIndex) mCard.addView(makeDivider())
        }
        body.addView(mCard)

        body.addView(makeSectionHeading("Hijri Date Adjustment (Moon Sighting)"))
        val hCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        hCard.addView(TextView(this).apply {
            text = "Hijri Offset: ${if (prefs.hijriAdjust > 0) "+${prefs.hijriAdjust}" else "${prefs.hijriAdjust}"} days"
            textSize = 14.5f; setTextColor(p.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hCard.addView(makeActionPill("−", filled = false) {
            prefs.hijriAdjust = prefs.hijriAdjust - 1; rebuildOpenOverlaysForTheme()
        })
        hCard.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(dp(8), 1) })
        hCard.addView(makeActionPill("+", filled = false) {
            prefs.hijriAdjust = prefs.hijriAdjust + 1; rebuildOpenOverlaysForTheme()
        })
        body.addView(hCard)

        scroll.addView(body)
        return scroll
    }

    private fun buildOffsetsBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(26))
        }
        body.addView(TextView(this).apply {
            text = "Apne mohalle ki masjid ke exact time se milane ke liye har Namaz mein -10 se +10 minute adjust karein."
            textSize = 12.5f; setTextColor(p.textSecondary); setPadding(dp(4), 0, dp(4), dp(10))
        })

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        val keys = listOf(
            "fajr" to "Fajr", "sunrise" to "Sunrise", "zuhr" to "Zuhr",
            "asr" to "Asr", "maghrib" to "Maghrib", "isha" to "Isha"
        )
        keys.forEachIndexed { i, (k, label) ->
            val cur = prefs.getOffset(k)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(11), dp(14), dp(11))
            }
            row.addView(TextView(this).apply {
                text = label; textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(makeActionPill("−", filled = false) {
                prefs.setOffset(k, cur - 1); recalcTimes(); PrayerAlarmScheduler.scheduleAllForToday(this); rebuildOpenOverlaysForTheme()
            })
            row.addView(TextView(this).apply {
                text = if (cur > 0) "+${cur}m" else "${cur}m"
                textSize = 13.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                gravity = Gravity.CENTER; minWidth = dp(50)
            })
            row.addView(makeActionPill("+", filled = false) {
                prefs.setOffset(k, cur + 1); recalcTimes(); PrayerAlarmScheduler.scheduleAllForToday(this); rebuildOpenOverlaysForTheme()
            })
            card.addView(row)
            if (i < keys.lastIndex) card.addView(makeDivider())
        }
        body.addView(card)
        scroll.addView(body)
        return scroll
    }

    private fun buildLocationBody(): View {
        val p = pal()
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(14))
        }

        /* 1-Tap GPS Sync Card (Does NOT run in background — 0 battery drain!) */
        val gpsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.activeRowBg, dp(16).toFloat(), p.accent, dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        gpsCard.addView(TextView(this).apply {
            text = "Current: ${prefs.cityName}"
            textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        gpsCard.addView(TextView(this).apply {
            text = "GPS 1-tap par sirf ek baar coordinates lega aur save kar dega (background tracking bilkul nahi)."
            textSize = 11.5f; setTextColor(p.textSecondary); setPadding(0, dp(3), 0, dp(10))
        })
        gpsCard.addView(makeActionPill("Detect My Location (1-Tap GPS)", filled = true) {
            requestGpsOnce()
        })
        wrap.addView(gpsCard)

        /* Offline City Search */
        val etCity = EditText(this).apply {
            hint = "Search city offline (e.g. Nalasopara, Mumbai, Bareilly)..."
            setHintTextColor(p.textSecondary); setTextColor(p.textPrimary); textSize = 14f
            background = WaqtTheme.roundedBox(p.surfaceElevated, dp(14).toFloat())
            setPadding(dp(14), dp(11), dp(14), dp(11))
            isSingleLine = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, dp(10)) }
        }
        wrap.addView(etCity)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        scroll.addView(listBox)
        wrap.addView(scroll)

        fun renderCities(q: String) {
            listBox.removeAllViews()
            val ql = q.trim().lowercase()
            val filtered = if (ql.isBlank()) WaqtData.OFFLINE_CITIES
                           else WaqtData.OFFLINE_CITIES.filter {
                               it.name.lowercase().contains(ql) || it.region.lowercase().contains(ql)
                           }
            filtered.forEachIndexed { i, c ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(16), dp(12), dp(16), dp(12))
                    setOnClickListener {
                        prefs.cityName = c.name
                        prefs.lat = c.lat
                        prefs.lng = c.lng
                        reloadMasjidWebViewIfOpen()
                        recalcTimes()
                        PrayerAlarmScheduler.scheduleAllForToday(this@MainActivity)
                        Toast.makeText(this@MainActivity, "Location set to ${c.name}", Toast.LENGTH_SHORT).show()
                        popOverlayAnimated()
                    }
                }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply {
                    text = c.name; textSize = 14.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
                })
                col.addView(TextView(this).apply {
                    text = c.region; textSize = 11.5f; setTextColor(p.textSecondary)
                })
                row.addView(col)
                if (prefs.cityName.equals(c.name, ignoreCase = true)) {
                    row.addView(TextView(this).apply {
                        text = "✓"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                    })
                }
                listBox.addView(row)
                if (i < filtered.lastIndex) listBox.addView(makeDivider())
            }
        }

        etCity.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { renderCities(s?.toString() ?: "") }
            override fun afterTextChanged(s: Editable?) {}
        })
        renderCities("")
        return wrap
    }

    private fun requestGpsOnce(forMasjidTab: Boolean = false) {
        gpsTriggeredForMasjid = forMasjidTab
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            locationPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        performOneShotGpsFetch()
    }

    @SuppressLint("MissingPermission")
    private fun performOneShotGpsFetch() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        val netOn = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        if (!gpsOn && !netOn) {
            AlertDialog.Builder(this)
                .setTitle("Turn on Location")
                .setMessage("Phone ka Location abhi OFF hai. Settings mein ja kar Location ON karein aur wapas aakar 1-tap sync karein (ya neeche offline city chunein).")
                .setPositiveButton("Location Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }

        val last = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        if (last != null) {
            applyGpsLocation(last)
            return
        }

        Toast.makeText(this, "Fetching GPS coordinates...", Toast.LENGTH_SHORT).show()
        val prov = if (netOn) LocationManager.NETWORK_PROVIDER else LocationManager.GPS_PROVIDER
        val listener = object : LocationListener {
            override fun onLocationChanged(loc: Location) {
                lm.removeUpdates(this)
                applyGpsLocation(loc)
            }
            @Deprecated("Deprecated in API")
            override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
        }
        try {
            lm.requestLocationUpdates(prov, 0L, 0f, listener, Looper.getMainLooper())
            tickerHandler.postDelayed({ lm.removeUpdates(listener) }, 10000L)
        } catch (_: Exception) {
            Toast.makeText(this, "Unable to read GPS — select city offline", Toast.LENGTH_SHORT).show()
        }
    }

    @Suppress("DEPRECATION")
    private fun applyGpsLocation(loc: Location) {
        prefs.lat = loc.latitude
        prefs.lng = loc.longitude
        reloadMasjidWebViewIfOpen()

        Thread {
            var resolved = "My Location"
            try {
                val gc = Geocoder(this, Locale.getDefault())
                val addrs = gc.getFromLocation(loc.latitude, loc.longitude, 1)
                if (!addrs.isNullOrEmpty()) {
                    val a = addrs[0]
                    resolved = a.subLocality ?: a.locality ?: a.subAdminArea ?: a.adminArea ?: "My Location"
                }
            } catch (_: Exception) {
                /* Offline fallback: nearest built-in city label if within 30km */
                val nearest = WaqtData.OFFLINE_CITIES.minByOrNull {
                    PrayerTimeEngine.distanceKm(loc.latitude, loc.longitude, it.lat, it.lng)
                }
                if (nearest != null && PrayerTimeEngine.distanceKm(loc.latitude, loc.longitude, nearest.lat, nearest.lng) <= 35.0) {
                    resolved = nearest.name
                }
            }
            runOnUiThread {
                prefs.cityName = resolved
                recalcTimes()
                PrayerAlarmScheduler.scheduleAllForToday(this)
                if (overlayTags.lastOrNull() == "location") {
                    Toast.makeText(this, "Location synced: $resolved", Toast.LENGTH_SHORT).show()
                    popOverlayAnimated()
                } else if (activeTab == 1 && masjidWebView != null) {
                    rebuildChrome()
                    reloadMasjidWebViewIfOpen()
                } else {
                    rebuildChrome()
                    renderActiveTab()
                }
            }
        }.start()
    }

    private fun buildAppearanceBody(): View {
        val p = pal()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(24))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(18), dp(16), dp(16), dp(16))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = "Dark Mode"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        col.addView(TextView(this).apply {
            text = if (prefs.darkMode) "On — dark theme enabled" else "Off — light theme enabled"
            textSize = 12.5f; setTextColor(p.textSecondary); setPadding(0, dp(2), 0, 0)
        })
        val sw = SwitchCompat(this).apply {
            isChecked = prefs.darkMode
            setOnCheckedChangeListener { _, chk -> setDarkTheme(chk) }
        }
        card.addView(col); card.addView(sw)
        card.setOnClickListener { sw.toggle() }
        body.addView(card)
        return body
    }

    private fun buildAboutBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(26))
        }
        val idCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(18).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        idCard.addView(WaqtLogoView(this).apply { layoutParams = LinearLayout.LayoutParams(dp(52), dp(52)) })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = "Hikmah Waqt"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        col.addView(TextView(this).apply {
            text = "Version $APP_VERSION • 100% Ad-Free & Offline"
            textSize = 12f; setTextColor(p.textSecondary)
        })
        idCard.addView(col)
        body.addView(idCard)

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(15), dp(16), dp(15))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
        }
        info.addView(TextView(this).apply {
            text = "Hikma Foundation × Cobra Golem Tech"
            textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
        })
        info.addView(TextView(this).apply {
            text = "Hikmah Waqt is an official, zero-ad, offline-first Islamic utility built for the Hikmah OS & Hikma Foundation ecosystem.\n\n• 4 Sunni Fiqhi Mazahib (Hanafi default + Shafi'i, Maliki, Hanbali)\n• Apparent Geocentric Solar Tawqeet + Local Masjid Offsets\n• Panj Ganj-e-Qadriya (Silsila-e-Aaliya Qadriya Razawiyya) + Fatiha Guide\n• Live Offline Qibla Compass & Nearby Sunni Masjid Finder\n\nDeveloper: Mohammed Salim Ahmed (Cobra Golem Tech)"
            textSize = 13f; setTextColor(p.textSecondary); setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(8), 0, 0)
        })
        body.addView(info)

        val links = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
        }
        links.addView(makeSettingsRow("GitHub Source (Open Source)", "cobragolem-tech/hikmahstore-android") { openExternalUrl(REPO_URL) })
        links.addView(makeDivider())
        links.addView(makeSettingsRow("Website", "cobragolem.in") { openExternalUrl(WEB_URL) })
        body.addView(links)

        scroll.addView(body)
        return scroll
    }

    /* ==================== THEME-AWARE QUICK DIALOGS (ASR FIQH + HIJRI DATE) ==================== */

    private fun showThemedChoiceDialog(title: String, items: List<String>, selectedIdx: Int, onPick: (Int) -> Unit) {
        val p = pal()
        val cardBg = if (p.dark) p.surfaceElevated else Color.WHITE
        val dlg = AlertDialog.Builder(this).create()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(cardBg, dp(22).toFloat(), p.divider, dp(1))
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }
        card.addView(TextView(this).apply {
            text = title; textSize = 17.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(dp(4), 0, dp(4), dp(12))
        })

        items.forEachIndexed { i, lbl ->
            val sel = (i == selectedIdx)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = WaqtTheme.roundedBox(if (sel) p.activeRowBg else Color.TRANSPARENT, dp(12).toFloat())
                setPadding(dp(12), dp(12), dp(12), dp(12))
                setOnClickListener {
                    dlg.dismiss()
                    onPick(i)
                }
            }
            row.addView(TextView(this).apply {
                text = lbl; textSize = 14f
                setTypeface(null, if (sel) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (sel) p.accent else p.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (sel) {
                row.addView(TextView(this).apply {
                    text = "✓"; textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                })
            }
            card.addView(row)
        }

        val cancelBtn = TextView(this).apply {
            text = "Cancel"; textSize = 13.5f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
            gravity = Gravity.END
            setPadding(dp(14), dp(10), dp(10), dp(6))
            setOnClickListener { dlg.dismiss() }
        }
        card.addView(cancelBtn)

        dlg.setView(card)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
    }

    private fun showQuickFiqhDialog() {
        val names = FiqhMazhab.values().map { "${it.label} — ${it.shadowRule}" }
        showThemedChoiceDialog("Select Fiqh / Mazhab (Asr)", names, prefs.fiqh.ordinal) { which ->
            prefs.fiqh = FiqhMazhab.values()[which]
            recalcTimes()
            PrayerAlarmScheduler.scheduleAllForToday(this)
            renderActiveTab()
        }
    }

    private fun showHijriAdjustDialog() {
        val opts = listOf("-2 days", "-1 day", "0 (Default)", "+1 day", "+2 days")
        val cur = (prefs.hijriAdjust + 2).coerceIn(0, 4)
        showThemedChoiceDialog("Adjust Hijri Date (Moon Sighting)", opts, cur) { which ->
            prefs.hijriAdjust = which - 2
            renderActiveTab()
        }
    }

    private fun openMapQuery(geoUri: String, webFallbackUrl: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(geoUri)))
        } catch (_: Exception) {
            openExternalUrl(webFallbackUrl)
        }
    }

    /* ==================== SMALL UI HELPERS ==================== */

    private fun makeCircleBtn(iconType: WaqtIconType, marginEndDp: Int, onClick: () -> Unit): FrameLayout {
        val p = pal()
        val wrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { setMargins(0, 0, dp(marginEndDp), 0) }
            background = WaqtTheme.roundedBox(p.surfaceElevated, dp(18).toFloat())
            setOnClickListener { onClick() }
        }
        wrap.addView(WaqtIconView(this, iconType, p.textPrimary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER)
        })
        return wrap
    }

    private fun makeActionPill(label: String, filled: Boolean, onClick: () -> Unit): TextView {
        val p = pal()
        return TextView(this).apply {
            text = label; textSize = 12.5f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
            setTextColor(if (filled) p.primaryBtnText else p.accent)
            background = if (filled) WaqtTheme.roundedBox(p.primaryBtnBg, dp(18).toFloat())
                         else WaqtTheme.roundedBox(Color.TRANSPARENT, dp(18).toFloat(), p.outlineStroke, dp(1))
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener { onClick() }
        }
    }

    private fun makeSectionHeading(title: String): TextView {
        return TextView(this).apply {
            text = title; textSize = 14.5f; setTypeface(null, Typeface.BOLD); setTextColor(pal().textPrimary)
            setPadding(dp(4), dp(14), dp(4), dp(6))
        }
    }

    private fun makeSettingsRow(title: String, sub: String, onClick: () -> Unit): LinearLayout {
        val p = pal()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply { text = title; textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary) })
        col.addView(TextView(this).apply { text = sub; textSize = 12f; setTextColor(p.textSecondary); setPadding(0, dp(2), 0, 0) })
        row.addView(col)
        row.addView(WaqtIconView(this, WaqtIconType.CHEVRON_RIGHT, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        })
        return row
    }

    private fun makeDivider(): View {
        return View(this).apply {
            setBackgroundColor(pal().divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
    }

    private fun makeEmptyMsg(msg: String): TextView {
        return TextView(this).apply {
            text = msg; textSize = 13f; setTextColor(pal().textSecondary)
            gravity = Gravity.CENTER; setPadding(dp(20), dp(26), dp(20), dp(26))
        }
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open link", Toast.LENGTH_SHORT).show()
        }
    }
}

