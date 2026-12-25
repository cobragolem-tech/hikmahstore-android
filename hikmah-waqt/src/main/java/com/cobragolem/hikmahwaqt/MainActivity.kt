package com.cobragolem.hikmahwaqt

import android.Manifest
import android.app.AlarmManager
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
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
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
import androidx.core.widget.TextViewCompat
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

class MainActivity : AppCompatActivity(), SensorEventListener {

    private companion object {
        const val APP_VERSION = "1.3.2"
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
    private var dayOffset = 0 // 0=Today, -1=Yesterday, +1=Tomorrow (auto-resets to 0 on resume!)
    private var todayTimes: DailyPrayerTimes? = null
    private var displayTimes: DailyPrayerTimes? = null
    private var pendingGpsMasjidLaunch = false
    private var activeWizardDialog: AlertDialog? = null
    private var wizardInProgress = false
    private var wizardFromSettings = false
    private var wizardDismissedThisSession = false
    private var wizardStatusHint: String? = null

    /* Live Home UI refs updated every second without tearing down layout */
    private var skyView: MasjidSkyView? = null
    private var tvEndLabel: TextView? = null
    private var tvCurrentEnds: TextView? = null
    private var tvNextStartLabel: TextView? = null
    private var tvNextStarts: TextView? = null
    private var tvLiveClock: TextView? = null
    private var tvHeroActiveName: TextView? = null
    private var tvHeroActiveTime: TextView? = null
    private var tvHeroNextLine: TextView? = null
    private var tvMakroohBanner: TextView? = null
    private var lastSkyUpdateMin = -1

    /* Tasbih state */
    private var tasbihMode = 0 // 0 = Panj Ganj-e-Qadriya, 1 = General Tasbih (default empty "none")
    private var selectedPanjSlot: PrayerSlot? = null
    private var duroodExpanded = false
    private var tvTasbihCount: TextView? = null
    private var tvTasbihTarget: TextView? = null
    private var tvTasbihTotal: TextView? = null

    /* Live Hijri refresh ref (updates immediately after Maghrib!) */
    private var tvHeroHijriLine: TextView? = null
    private var lastAfterMaghribFlag: Boolean? = null

    /* Qibla Compass Sensors + Real Field Interference Detection */
    private var sensorManager: SensorManager? = null
    private var qiblaCompassView: QiblaCompassView? = null
    private var tvQiblaStatus: TextView? = null
    private var tvQiblaAccuracy: TextView? = null
    private var figure8Container: LinearLayout? = null
    private var figure8View: Figure8CalibrationView? = null
    private var tvFigure8Hint: TextView? = null
    private var lastSmoothedAzimuth = 0f
    private var wasAlignedLast = false
    private var sensorReportedAcc = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
    private var lastMagFieldUt = 45f
    private val accelVals = FloatArray(3)
    private val magVals = FloatArray(3)
    private var hasAccel = false
    private var hasMag = false

    /* Remote Azan list session cache */
    private var remoteNormalAzans: List<RemoteAzanItem>? = null
    private var remoteFajrAzans: List<RemoteAzanItem>? = null
    private var loadingNormalAzans = false
    private var loadingFajrAzans = false
    private val downloadingAzans = mutableSetOf<String>()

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
        if (ok) {
            prefs.initialLocationDone = true
            wizardStatusHint = null
            performOneShotGpsFetch(silentIfGpsOff = wizardInProgress)
        } else {
            pendingGpsMasjidLaunch = false
            if (wizardInProgress) {
                wizardStatusHint = "Location permission nahi mili — dobara 'Allow Location' dabayein."
            } else {
                Toast.makeText(this, "Location permission denied — use offline city search", Toast.LENGTH_LONG).show()
            }
        }
        if (wizardInProgress) {
            tickerHandler.postDelayed({ showOrRefreshSetupWizard(fromSettings = wizardFromSettings) }, 220L)
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        PrayerAlarmScheduler.scheduleAllForToday(this)
        LiveWaqtService.sync(this)
        wizardStatusHint = if (granted || hasNotifPermission()) null
                           else "Notification permission abhi OFF hai — Allow karein."
        if (wizardInProgress) {
            tickerHandler.postDelayed({ showOrRefreshSetupWizard(fromSettings = wizardFromSettings) }, 220L)
        }
    }

    private fun pal(): WaqtPalette = if (prefs.darkMode) WaqtTheme.DARK else WaqtTheme.LIGHT
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = WaqtPrefs(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        recalcTimes()
        PrayerAlarmScheduler.scheduleAllForToday(this)

        /* Permissions are handled cleanly step-by-step by the Setup Wizard */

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
        LiveWaqtService.sync(this)

        if (intent?.getBooleanExtra("open_location_refresh", false) == true) {
            requestGpsOnce()
        }

        /* Launch Guided Step-by-Step Setup Wizard until all permissions are completed */
        if (!isAllSetupComplete()) {
            tickerHandler.postDelayed({
                if (!isFinishing && !isDestroyed && !wizardDismissedThisSession && !isAllSetupComplete()) {
                    wizardInProgress = true
                    wizardFromSettings = false
                    showOrRefreshSetupWizard(fromSettings = false)
                }
            }, 450L)
        }
    }

    override fun onResume() {
        super.onResume()
        /* Always reset temporary day browsing back to Today when returning to app */
        val wasOffset = (dayOffset != 0)
        dayOffset = 0
        recalcTimes()
        PrayerAlarmScheduler.scheduleAllForToday(this)
        LiveWaqtService.sync(this)
        if (wasOffset && activeTab == 0 && overlayViews.isEmpty()) {
            renderActiveTab()
        }
        if (overlayTags.isNotEmpty()) rebuildOpenOverlaysForTheme()
        tickerHandler.removeCallbacks(tickerRunnable)
        tickerHandler.post(tickerRunnable)
        if (activeTab == 3) startCompassSensors()

        /* Auto-verify permissions on return from Settings & advance Step-by-Step Wizard! */
        if (wizardInProgress || (!prefs.bgSetupPrompted && !wizardDismissedThisSession && !isAllSetupComplete())) {
            tickerHandler.postDelayed({
                if (!isFinishing && !isDestroyed) {
                    showOrRefreshSetupWizard(fromSettings = wizardFromSettings)
                }
            }, 250L)
        }
    }

    override fun onPause() {
        super.onPause()
        tickerHandler.removeCallbacks(tickerRunnable)
        stopCompassSensors()
        AzanManager.stopPreview()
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
        val now = Calendar.getInstance()
        todayTimes = PrayerTimeEngine.calculateForDate(
            now, prefs.lat, prefs.lng, prefs.fiqh, prefs.calcMethod, prefs.allOffsets()
        )
        displayTimes = if (dayOffset == 0) {
            todayTimes
        } else {
            val cal = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, dayOffset) }
            PrayerTimeEngine.calculateForDate(
                cal, prefs.lat, prefs.lng, prefs.fiqh, prefs.calcMethod, prefs.allOffsets()
            )
        }
    }

    private fun shiftDay(delta: Int) {
        val next = (dayOffset + delta).coerceIn(-30, 30)
        if (next == dayOffset) return
        dayOffset = next
        recalcTimes()
        renderActiveTab()
    }

    private fun vibratePulse(longPulse: Boolean = false) {
        if (!prefs.tasbihVibration) return
        try {
            @Suppress("DEPRECATION")
            val vib = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val effect = if (longPulse) {
                    VibrationEffect.createWaveform(longArrayOf(0, 90, 75, 110, 75, 120), -1)
                } else {
                    VibrationEffect.createOneShot(22L, VibrationEffect.DEFAULT_AMPLITUDE)
                }
                vib.vibrate(effect)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(if (longPulse) 260L else 22L)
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
        val titleTv = TextView(this).apply {
            text = "Hikmah Waqt"
            includeFontPadding = false
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_VERTICAL
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(dp(8), 0, dp(6), 0)
            layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f)
        }
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            titleTv, 11, 18, 1, TypedValue.COMPLEX_UNIT_SP
        )
        topBar.addView(titleTv)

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
            maxWidth = dp(96)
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
        activeTab = idx
        if (idx == 3) startCompassSensors() else stopCompassSensors()
        rebuildChrome()
        renderActiveTab()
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
            "azan_theme" -> buildAzanThemeBody()
            "azan_normal" -> buildAzanPickerBody(forFajr = false)
            "azan_fajr" -> buildAzanPickerBody(forFajr = true)
            "fatiha" -> buildFatihaBody()
            "fiqh" -> buildFiqhSettingsBody()
            "offsets" -> buildOffsetsBody()
            "location" -> buildLocationBody()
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
        AzanManager.stopPreview()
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
        skyView = null; tvEndLabel = null; tvCurrentEnds = null
        tvNextStartLabel = null; tvNextStarts = null; tvLiveClock = null
        tvHeroActiveName = null; tvHeroActiveTime = null; tvHeroNextLine = null
        tvMakroohBanner = null
        tvTasbihCount = null; tvTasbihTarget = null; tvTasbihTotal = null
        tvHeroHijriLine = null; qiblaCompassView = null; tvQiblaStatus = null; tvQiblaAccuracy = null; figure8Container = null; figure8View = null; tvFigure8Hint = null

        contentContainer.removeAllViews()
        when (activeTab) {
            0 -> contentContainer.addView(buildWaqtHomeTab())
            1 -> contentContainer.addView(buildMasjidTab())
            2 -> contentContainer.addView(buildTasbihTab())
            3 -> contentContainer.addView(buildQiblaTab())
        }
        updateLiveTick()
    }

    /* ==================== TAB 0: WAQT HOME (NEW HERO SPLIT + SWIPE DATE BROWSE) ==================== */

    @SuppressLint("ClickableViewAccessibility")
    private fun buildWaqtHomeTab(): View {
        val p = pal()
        val viewingToday = (dayOffset == 0)
        val times = (if (viewingToday) todayTimes else displayTimes) ?: return View(this)
        val now = Calendar.getInstance()
        val targetCal = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, dayOffset) }
        val afterMaghribNow = PrayerTimeEngine.isAfterMaghrib(now, todayTimes ?: times)
        lastAfterMaghribFlag = afterMaghribNow
        val hijri = PrayerTimeEngine.getHijriDate(targetCal, prefs.hijriAdjust, afterMaghrib = afterMaghribNow)
        val status = PrayerTimeEngine.getLiveStatus(now, todayTimes ?: times)
        val gregStr = SimpleDateFormat("EEE, dd MMM yyyy", Locale.US).format(targetCal.time)
        val clockStr = SimpleDateFormat("hh:mm:ss a", Locale.US).format(now.time)

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(4), dp(14), dp(26))
        }

        /* 1. LIVE 2.5D MASJID + GARDEN + REAL-TIME SUN/MOON HERO CARD */
        val heroFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(274)).apply {
                setMargins(0, 0, 0, dp(12))
            }
        }
        val sky = MasjidSkyView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        sky.updateSky(now.get(Calendar.HOUR_OF_DAY) * 60f + now.get(Calendar.MINUTE), todayTimes ?: times)
        skyView = sky
        heroFrame.addView(sky)

        val heroOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(12))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        /* Top Split Row:
         *  LEFT (Up/Down): Ends In (Top) + Next Starts In (Bottom) + Live Clock
         *  RIGHT: Big Current Prayer Name + Current Time + Small Next Prayer Name & Time
         */
        val splitRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.05f)
        }
        if (viewingToday) {
            val endLbl = TextView(this).apply {
                text = "${status.currentTitle} ends in"
                textSize = 11f
                setTextColor(Color.parseColor("#D1FAE5"))
            }
            val endVal = TextView(this).apply {
                text = PrayerTimeEngine.formatCountdown(status.currentEndsInSec)
                textSize = 18.5f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, dp(1), 0, dp(6))
            }
            val nxtLbl = TextView(this).apply {
                text = "${status.nextTitle} starts in"
                textSize = 10.5f
                setTextColor(Color.parseColor("#A7F3D0"))
            }
            val nxtVal = TextView(this).apply {
                text = PrayerTimeEngine.formatCountdown(status.nextStartsInSec)
                textSize = 15.5f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#86EFAC"))
                setPadding(0, dp(1), 0, dp(6))
            }
            val clkTv = TextView(this).apply {
                text = clockStr
                textSize = 11f
                includeFontPadding = false
                setTextColor(Color.parseColor("#E2E8F0"))
            }
            tvEndLabel = endLbl
            tvCurrentEnds = endVal
            tvNextStartLabel = nxtLbl
            tvNextStarts = nxtVal
            tvLiveClock = clkTv
            leftCol.addView(endLbl)
            leftCol.addView(endVal)
            leftCol.addView(nxtLbl)
            leftCol.addView(nxtVal)
            leftCol.addView(clkTv)
        } else {
            val dayBadgeText = when (dayOffset) {
                -1 -> "Yesterday (-1 Day)"
                1 -> "Tomorrow (+1 Day)"
                else -> if (dayOffset > 0) "+$dayOffset Days Ahead" else "$dayOffset Days Ago"
            }
            leftCol.addView(TextView(this).apply {
                text = "TEMPORARY PREVIEW"
                textSize = 10f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#FDE68A"))
            })
            leftCol.addView(TextView(this).apply {
                text = dayBadgeText
                textSize = 16.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, dp(2), 0, dp(10))
            })
            leftCol.addView(TextView(this).apply {
                text = "↺ Today"
                textSize = 12f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#052E16"))
                background = WaqtTheme.roundedBox(Color.parseColor("#34D399"), dp(16).toFloat())
                setPadding(dp(14), dp(7), dp(14), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
                setOnClickListener {
                    dayOffset = 0
                    recalcTimes()
                    renderActiveTab()
                }
            })
        }

        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 0.95f)
        }
        val activeNameTv = TextView(this).apply {
            text = if (viewingToday) status.currentTitle else SimpleDateFormat("dd MMM", Locale.US).format(targetCal.time)
            textSize = 24f
            includeFontPadding = false
            gravity = Gravity.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        val activeTimeTv = TextView(this).apply {
            text = if (viewingToday) PrayerTimeEngine.formatMinutes12h(status.currentStartMin)
                   else SimpleDateFormat("EEEE", Locale.US).format(targetCal.time)
            textSize = 14f
            gravity = Gravity.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#D1FAE5"))
            setPadding(0, dp(3), 0, dp(8))
        }
        val nextInfoTv = TextView(this).apply {
            text = if (viewingToday) "Next: ${status.nextTitle} • ${PrayerTimeEngine.formatMinutes12h(status.nextStartMin)}"
                   else "Fajr ${PrayerTimeEngine.formatMinutes12h(times.fajrMin)}"
            textSize = 11.5f
            gravity = Gravity.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#86EFAC"))
        }
        tvHeroActiveName = activeNameTv
        tvHeroActiveTime = activeTimeTv
        tvHeroNextLine = nextInfoTv
        rightCol.addView(activeNameTv)
        rightCol.addView(activeTimeTv)
        rightCol.addView(nextInfoTv)

        splitRow.addView(leftCol)
        splitRow.addView(rightCol)
        heroOverlay.addView(splitRow)

        /* Centered Durood Sharif Banner between Namaz Timings & Hijri Date Bar */
        val duroodBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(6), dp(2), dp(6), dp(8))
        }
        duroodBox.addView(TextView(this).apply {
            text = "اَلصَّلٰوةُ وَالسَّلَامُ عَلَيْكَ يَا رَسُوْلَ اللّٰهِ ﷺ"
            textSize = 15.5f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#FEF9C3"))
        })
        duroodBox.addView(TextView(this).apply {
            text = "Assalatu Wassalamu 'Alayka Ya RasulAllah ﷺ"
            textSize = 10.5f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(0, dp(2), 0, 0)
        })
        heroOverlay.addView(duroodBox)

        /* Bottom Hijri Date Bar with Left (‹) / Right (›) Buttons + Swipe Left/Right Gesture! */
        val dateBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(Color.argb(135, 10, 26, 18), dp(14).toFloat())
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }

        val btnPrevDay = TextView(this).apply {
            text = "‹"
            textSize = 22f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = WaqtTheme.roundedBox(Color.argb(65, 255, 255, 255), dp(14).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(36))
            setOnClickListener { shiftDay(-1) }
        }

        val dateCenter = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val hijriTv = TextView(this).apply {
            text = "${hijri.arabicDayName} (${hijri.urduDayName}) • ${hijri.day} ${hijri.monthName} ${hijri.year} AH"
            textSize = 11.5f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
        }
        tvHeroHijriLine = hijriTv
        dateCenter.addView(hijriTv)
        dateCenter.addView(TextView(this).apply {
            text = "$gregStr • Sehri ${PrayerTimeEngine.formatMinutes12h(times.sehriEndMin)} • Iftar ${PrayerTimeEngine.formatMinutes12h(times.maghribMin)}"
            textSize = 10f
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.parseColor("#D1FAE5"))
            setPadding(0, dp(2), 0, 0)
        })

        /* Swipe Left -> Next Day (+1) | Swipe Right -> Prev Day (-1) | Tap -> Hijri Moon Sighting Adjust */
        var downX = 0f
        var downY = 0f
        dateCenter.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    if (abs(dx) > dp(34) && abs(dx) > abs(dy)) {
                        if (dx < 0f) shiftDay(1) else shiftDay(-1)
                    } else if (abs(dx) < dp(12) && abs(dy) < dp(12)) {
                        showHijriAdjustDialog()
                    }
                    true
                }
                else -> false
            }
        }

        val btnNextDay = TextView(this).apply {
            text = "›"
            textSize = 22f
            includeFontPadding = false
            gravity = Gravity.CENTER
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = WaqtTheme.roundedBox(Color.argb(65, 255, 255, 255), dp(14).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(36))
            setOnClickListener { shiftDay(1) }
        }

        dateBox.addView(btnPrevDay)
        dateBox.addView(dateCenter)
        dateBox.addView(btnNextDay)
        heroOverlay.addView(dateBox)

        heroFrame.addView(heroOverlay)
        body.addView(heroFrame)

        /* Live Makrooh Warning Banner (Only visible on Today during the 3 Mamnu Auqat!) */
        val warnTv = TextView(this).apply {
            text = if (viewingToday) (status.makroohWarning ?: "") else ""
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.warnText)
            background = WaqtTheme.roundedBox(p.warnBg, dp(12).toFloat())
            setPadding(dp(14), dp(10), dp(14), dp(10))
            visibility = if (viewingToday && status.makroohWarning != null) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }
        tvMakroohBanner = warnTv
        body.addView(warnTv)

        /* 2. FIVE FARZ NAMAZ CARD */
        val hdrTitle = if (viewingToday) "Farz Namaz Timings  (${prefs.fiqh.label})"
                       else "Farz Namaz — ${SimpleDateFormat("dd MMM", Locale.US).format(targetCal.time)} (${prefs.fiqh.label})"
        body.addView(makeSectionHeading(hdrTitle))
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
            val isActive = viewingToday && (status.activeFarz == slot)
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

        /* 3. NAFL NAMAZ TIMINGS */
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

        /* 4. 3 MAMNU / MAKROOH-E-TAHRIMI AUQAT */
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

        if (dayOffset == 0) {
            tvEndLabel?.text = "${st.currentTitle} ends in"
            tvCurrentEnds?.text = PrayerTimeEngine.formatCountdown(st.currentEndsInSec)
            tvNextStartLabel?.text = "${st.nextTitle} starts in"
            tvNextStarts?.text = PrayerTimeEngine.formatCountdown(st.nextStartsInSec)
            tvLiveClock?.text = SimpleDateFormat("hh:mm:ss a", Locale.US).format(now.time)
            tvHeroActiveName?.text = st.currentTitle
            tvHeroActiveTime?.text = PrayerTimeEngine.formatMinutes12h(st.currentStartMin)
            tvHeroNextLine?.text = "Next: ${st.nextTitle} • ${PrayerTimeEngine.formatMinutes12h(st.nextStartMin)}"

            tvMakroohBanner?.let {
                if (st.makroohWarning != null) {
                    it.text = st.makroohWarning
                    it.visibility = View.VISIBLE
                } else {
                    it.visibility = View.GONE
                }
            }
        }
        val afterM = PrayerTimeEngine.isAfterMaghrib(now, times)
        if (lastAfterMaghribFlag != null && afterM != lastAfterMaghribFlag) {
            lastAfterMaghribFlag = afterM
            val tCal = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_MONTH, dayOffset) }
            val h = PrayerTimeEngine.getHijriDate(tCal, prefs.hijriAdjust, afterMaghrib = afterM)
            tvHeroHijriLine?.text = "${h.arabicDayName} (${h.urduDayName}) • ${h.day} ${h.monthName} ${h.year} AH"
            LiveWaqtService.sync(this)
        }
        val minNow = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        if (minNow != lastSkyUpdateMin) {
            lastSkyUpdateMin = minNow
            skyView?.updateSky(minNow.toFloat(), times)
        }
    }

    /* ==================== TAB 1: CLEAN NEARBY SUNNI MASJID FINDER (DIRECT GOOGLE MAPS!) ==================== */

    private fun launchSunniMasjidOnGoogleMaps(useCityQuery: Boolean) {
        val query = if (useCityQuery && prefs.cityName.isNotBlank() && prefs.cityName != "My Location") {
            "${prefs.cityName} Sunni Masjid"
        } else {
            "Sunni Masjid near me"
        }
        val encoded = Uri.encode(query)
        val geoUri = "geo:${prefs.lat},${prefs.lng}?q=$encoded"
        val webUrl = "https://www.google.com/maps/search/?api=1&query=$encoded"
        openMapQuery(geoUri, webUrl)
    }

    private fun buildMasjidTab(): View {
        val p = pal()
        val root = FrameLayout(this).apply {
            setPadding(dp(20), dp(20), dp(20), dp(24))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = WaqtTheme.roundedBox(p.surface, dp(24).toFloat(), p.divider, dp(1))
            setPadding(dp(22), dp(28), dp(22), dp(24))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }

        /* Crisp Emerald Masjid Emblem */
        val iconCircle = FrameLayout(this).apply {
            background = WaqtTheme.roundedBox(p.activeRowBg, dp(38).toFloat(), p.accent, dp(2))
            layoutParams = LinearLayout.LayoutParams(dp(76), dp(76)).apply {
                setMargins(0, 0, 0, dp(18))
            }
        }
        iconCircle.addView(WaqtIconView(this, WaqtIconType.MASJID, p.accent, filled = true).apply {
            layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
        })
        card.addView(iconCircle)

        card.addView(TextView(this).apply {
            text = "Find Nearby Sunni Masjid"
            textSize = 20f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            gravity = Gravity.CENTER
        })

        card.addView(TextView(this).apply {
            text = "Saved Location: ${prefs.cityName}\nGoogle Maps par seedha '${prefs.cityName} Sunni Masjid' aur directions khulega — fast & accurate."
            textSize = 13f
            setTextColor(p.textSecondary)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(4), dp(8), dp(4), dp(22))
        })

        /* Primary Button: Search Saved City + "Sunni Masjid" directly on Google Maps */
        card.addView(TextView(this).apply {
            text = "Find Sunni Masjid (${prefs.cityName})"
            textSize = 14.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(p.primaryBtnText)
            background = WaqtTheme.roundedBox(p.primaryBtnBg, dp(22).toFloat())
            setPadding(dp(18), dp(14), dp(18), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
            setOnClickListener { launchSunniMasjidOnGoogleMaps(useCityQuery = true) }
        })

        /* Secondary Button: Live GPS + "Sunni Masjid near me" */
        card.addView(TextView(this).apply {
            text = "Use Live GPS → Sunni Masjid Near Me"
            textSize = 13.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(p.accent)
            background = WaqtTheme.roundedBox(Color.TRANSPARENT, dp(22).toFloat(), p.outlineStroke, dp(1))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                pendingGpsMasjidLaunch = true
                requestGpsOnce()
            }
        })

        card.addView(TextView(this).apply {
            text = "Note: Naye ilaqe mein namaz se pehle local tasdeeq zaroor karein."
            textSize = 11.5f
            setTextColor(p.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })

        root.addView(card)
        return root
    }

    /* ==================== TAB 2: TASBIH (PANJ GANJ + EMPTY GENERAL TASBIH + CUSTOM PRESETS + HARD STOP) ==================== */

    private fun resolveSelectedGeneralZikr(): GeneralZikr? {
        val id = prefs.selectedGeneralZikrId
        if (id == "none") return null
        val all = prefs.getCustomZikrs() + WaqtData.GENERAL_ZIKR
        return all.firstOrNull { it.id == id }
    }

    private fun currentTasbihIdAndTarget(): Pair<String, Int> {
        return if (tasbihMode == 0) {
            val slot = resolveActivePanjSlot()
            "panj_${slot.key}" to 100
        } else {
            val z = resolveSelectedGeneralZikr()
            if (z == null) "gen_free" to 0 else "gen_${z.id}" to z.target
        }
    }

    private fun resolveActivePanjSlot(): PrayerSlot {
        selectedPanjSlot?.let { return it }
        val t = todayTimes ?: return PrayerSlot.FAJR
        return PrayerTimeEngine.getLiveStatus(Calendar.getInstance(), t).activeWazifaSlot
    }

    private fun incrementCurrentTasbih() {
        val (id, target) = currentTasbihIdAndTarget()
        val cur = prefs.getTasbihCount(id)

        /* HARD STOP AT TARGET: Cannot exceed preset target + strong vibration! */
        if (target > 0 && cur >= target) {
            vibratePulse(longPulse = true)
            Toast.makeText(this, "Target ($target) mukammal ho chuka hai! Reset dabakar dobara shuru karein.", Toast.LENGTH_SHORT).show()
            return
        }

        val next = cur + 1
        prefs.setTasbihCount(id, next)
        prefs.totalTasbihLifetime = prefs.totalTasbihLifetime + 1

        if (target > 0 && next == target) {
            vibratePulse(longPulse = true)
            val msg = if (tasbihMode == 0) {
                "MashaAllah! 100 complete — Aakhir mein 11 baar Durood-e-Ghausia padhein"
            } else {
                "MashaAllah! Target ($target) complete!"
            }
            Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        } else {
            vibratePulse(longPulse = false)
        }
        tvTasbihCount?.text = next.toString()
        tvTasbihTarget?.text = if (target > 0) "$next / $target" else "Free Counter"
        tvTasbihTotal?.text = "Total Zikr: ${prefs.totalTasbihLifetime}"
    }

    private fun buildTasbihTab(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(28))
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

        /* 2. Panj Ganj Header (Only in Panj Ganj Mode) */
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
        }

        /* 3. Main Full-Focus Tasbih Counter Card */
        val (curId, target) = currentTasbihIdAndTarget()
        val curCount = prefs.getTasbihCount(curId)
        val selGeneral = if (tasbihMode == 1) resolveSelectedGeneralZikr() else null

        val counterCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = WaqtTheme.roundedBox(p.surface, dp(22).toFloat(), p.divider, dp(1))
            setPadding(dp(18), dp(20), dp(18), dp(18))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, if (tasbihMode == 1) dp(12) else 0, 0, 0) }
        }

        if (tasbihMode == 0) {
            val w = WaqtData.PANJ_GANJ.first { it.slot == resolveActivePanjSlot() }
            counterCard.addView(TextView(this).apply {
                text = w.arabic; textSize = 28f; setTypeface(null, Typeface.BOLD)
                setTextColor(p.accent); gravity = Gravity.CENTER
            })
            counterCard.addView(TextView(this).apply {
                text = w.translit; textSize = 16.5f; setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary); gravity = Gravity.CENTER; setPadding(0, dp(6), 0, dp(2))
            })
            counterCard.addView(TextView(this).apply {
                text = w.meaning; textSize = 12f; setTextColor(p.textSecondary); gravity = Gravity.CENTER
            })
        } else if (selGeneral != null) {
            if (selGeneral.arabic.isNotBlank()) {
                counterCard.addView(TextView(this).apply {
                    text = selGeneral.arabic
                    textSize = if (selGeneral.arabic.length > 40) 17f else 26f
                    setTypeface(null, Typeface.BOLD); setTextColor(p.accent); gravity = Gravity.CENTER
                })
            }
            counterCard.addView(TextView(this).apply {
                text = selGeneral.title
                textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
                gravity = Gravity.CENTER; setPadding(0, dp(4), 0, dp(2))
            })
            counterCard.addView(TextView(this).apply {
                text = if (selGeneral.target > 0) "Target: ${selGeneral.target} martaba (Auto-stop + Vibrate)" else "Unlimited counter"
                textSize = 11.5f; setTextColor(p.textSecondary); gravity = Gravity.CENTER
            })
        }
        /* NOTE: When tasbihMode == 1 && selGeneral == null ("none"), NOTHING is printed above — clean empty Tasbih! */

        val circleDp = if (tasbihMode == 1 && selGeneral == null) 208 else 172
        val tapCircle = FrameLayout(this).apply {
            background = WaqtTheme.roundedBox(p.activeRowBg, dp(circleDp / 2).toFloat(), p.accent, dp(3))
            layoutParams = LinearLayout.LayoutParams(dp(circleDp), dp(circleDp)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, dp(if (tasbihMode == 1 && selGeneral == null) 22 else 16), 0, dp(20))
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
            textSize = if (tasbihMode == 1 && selGeneral == null) 54f else 44f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            gravity = Gravity.CENTER
        }
        val tgtTv = TextView(this).apply {
            text = if (target > 0) "$curCount / $target" else "Free Counter"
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
            text = "Tip: Volume Up/Down button se bhi count kar sakte hain."
            textSize = 11f; setTextColor(p.textSecondary); gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        body.addView(counterCard)

        /* 4. BELOW TASBIH: General Dua Presets List (None + Custom + Built-in) when in General Mode! */
        if (tasbihMode == 1) {
            val hdrRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(18), dp(2), dp(8))
            }
            hdrRow.addView(TextView(this).apply {
                text = "Select Dua / Zikr Preset"
                textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            hdrRow.addView(makeActionPill("+ Add Custom", filled = true) {
                showAddCustomZikrDialog()
            })
            body.addView(hdrRow)

            val listCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            }

            /* Row 0: None (Empty Free Tasbih) */
            val noneSel = (prefs.selectedGeneralZikrId == "none")
            val noneRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                if (noneSel) setBackgroundColor(p.activeRowBg)
                setPadding(dp(14), dp(13), dp(14), dp(13))
                setOnClickListener {
                    prefs.selectedGeneralZikrId = "none"
                    renderActiveTab()
                }
            }
            val nCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            nCol.addView(TextView(this).apply {
                text = "None (Khali / Free Tasbih)"
                textSize = 14.5f; setTypeface(null, Typeface.BOLD)
                setTextColor(if (noneSel) p.accent else p.textPrimary)
            })
            nCol.addView(TextView(this).apply {
                text = "Bina kisi dua ke apni marzi ki tasbih padhein (Unlimited)"
                textSize = 11.5f; setTextColor(p.textSecondary)
            })
            noneRow.addView(nCol)
            if (noneSel) {
                noneRow.addView(TextView(this).apply {
                    text = "✓"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                })
            }
            listCard.addView(noneRow)

            val allPresets = prefs.getCustomZikrs() + WaqtData.GENERAL_ZIKR
            for (z in allPresets) {
                listCard.addView(makeDivider())
                val isSel = (prefs.selectedGeneralZikrId == z.id)
                val zRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    if (isSel) setBackgroundColor(p.activeRowBg)
                    setPadding(dp(14), dp(12), dp(12), dp(12))
                    setOnClickListener {
                        prefs.selectedGeneralZikrId = z.id
                        renderActiveTab()
                    }
                }
                val zCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                zCol.addView(TextView(this).apply {
                    text = z.title + if (z.isCustom) "  ★" else ""
                    textSize = 14.5f; setTypeface(null, Typeface.BOLD)
                    setTextColor(if (isSel) p.accent else p.textPrimary)
                })
                val tLabel = if (z.target > 0) "Target: ${z.target}" else "Unlimited"
                val subTxt = if (z.arabic.isNotBlank()) "$tLabel  •  ${z.arabic}" else tLabel
                zCol.addView(TextView(this).apply {
                    text = subTxt; textSize = 11.5f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setTextColor(p.textSecondary); setPadding(0, dp(2), dp(8), 0)
                })
                zRow.addView(zCol)
                if (isSel) {
                    zRow.addView(TextView(this).apply {
                        text = "✓"; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                        setPadding(dp(4), 0, dp(6), 0)
                    })
                }
                if (z.isCustom) {
                    val delBtn = FrameLayout(this).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
                        setOnClickListener {
                            prefs.deleteCustomZikr(z.id)
                            Toast.makeText(this@MainActivity, "Removed '${z.title}'", Toast.LENGTH_SHORT).show()
                            renderActiveTab()
                        }
                    }
                    delBtn.addView(WaqtIconView(this, WaqtIconType.CLOSE, p.textSecondary).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
                    })
                    zRow.addView(delBtn)
                }
                listCard.addView(zRow)
            }
            body.addView(listCard)
        }

        /* 5. Quick Shortcut Card -> Fatiha ka Tareeqa */
        val fatihaCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(16), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(14), 0, 0) }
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

    private fun showAddCustomZikrDialog() {
        val p = pal()
        val cardBg = if (p.dark) p.surfaceElevated else Color.WHITE
        val dlg = AlertDialog.Builder(this).create()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(cardBg, dp(22).toFloat(), p.divider, dp(1))
            setPadding(dp(20), dp(20), dp(20), dp(16))
        }
        card.addView(TextView(this).apply {
            text = "Add Custom Dua / Zikr"
            textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(0, 0, 0, dp(12))
        })

        fun makeInput(hintStr: String, numeric: Boolean = false, defVal: String = ""): EditText {
            return EditText(this).apply {
                hint = hintStr
                setText(defVal)
                setHintTextColor(p.textSecondary)
                setTextColor(p.textPrimary)
                textSize = 14f
                isSingleLine = true
                if (numeric) inputType = InputType.TYPE_CLASS_NUMBER
                background = WaqtTheme.roundedBox(p.surface, dp(12).toFloat(), p.outlineStroke, dp(1))
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(10)) }
            }
        }

        val etTitle = makeInput("Dua / Zikr Name (e.g. Ya Lateefu)")
        val etArabic = makeInput("Arabic Text (Optional)")
        val etTarget = makeInput("Target Count (e.g. 100, or 0 for Unlimited)", numeric = true, defVal = "100")
        card.addView(etTitle)
        card.addView(etArabic)
        card.addView(etTarget)

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        btnRow.addView(TextView(this).apply {
            text = "Cancel"; textSize = 13.5f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.textSecondary)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            setOnClickListener { dlg.dismiss() }
        })
        btnRow.addView(TextView(this).apply {
            text = "Save Preset"; textSize = 13.5f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.primaryBtnText)
            background = WaqtTheme.roundedBox(p.primaryBtnBg, dp(18).toFloat())
            setPadding(dp(18), dp(9), dp(18), dp(9))
            setOnClickListener {
                val nm = etTitle.text.toString().trim()
                if (nm.isEmpty()) {
                    Toast.makeText(this@MainActivity, "Please enter a Dua/Zikr name", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val tgt = etTarget.text.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 100
                val saved = prefs.addCustomZikr(nm, etArabic.text.toString().trim(), tgt)
                prefs.selectedGeneralZikrId = saved.id
                dlg.dismiss()
                renderActiveTab()
                Toast.makeText(this@MainActivity, "Added '${saved.title}'", Toast.LENGTH_SHORT).show()
            }
        })
        card.addView(btnRow)

        dlg.setView(card)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
    }

    /* ==================== TAB 3: LIVE MAGNETIC QIBLA COMPASS (ACCURACY + FIGURE-8) ==================== */

    private fun startCompassSensors() {
        val sm = sensorManager ?: return
        val rot = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (rot != null) {
            sm.registerListener(this, rot, SensorManager.SENSOR_DELAY_UI)
        } else {
            sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
        }
        /* Always listen to Magnetometer to measure real magnetic field (µT) and detect metal interference! */
        sm.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let {
            sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    private fun stopCompassSensors() {
        sensorManager?.unregisterListener(this)
    }

    private fun computeEffectiveCompassAccuracy(): Int {
        /* Earth's true magnetic field is ~25..65 µT. Outside this range = real interference even if sensor lies "HIGH"! */
        val fieldLevel = when {
            lastMagFieldUt < 18f || lastMagFieldUt > 85f -> SensorManager.SENSOR_STATUS_ACCURACY_LOW
            lastMagFieldUt < 24f || lastMagFieldUt > 68f -> SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
            else -> SensorManager.SENSOR_STATUS_ACCURACY_HIGH
        }
        val repLevel = when (sensorReportedAcc) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> SensorManager.SENSOR_STATUS_ACCURACY_HIGH
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
            else -> SensorManager.SENSOR_STATUS_ACCURACY_LOW
        }
        return minOf(fieldLevel, repLevel)
    }

    private fun updateCompassAccuracyUi() {
        val p = pal()
        val accTv = tvQiblaAccuracy ?: return
        val eff = computeEffectiveCompassAccuracy()

        val prefix = "Sensor Accuracy: "
        val suffix: String
        val col: Int
        when (eff) {
            SensorManager.SENSOR_STATUS_ACCURACY_HIGH -> {
                suffix = "High ✓"
                col = Color.parseColor("#22C55E")
                figure8Container?.visibility = View.GONE
            }
            SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM -> {
                suffix = "Medium ✕"
                col = Color.parseColor("#F59E0B")
                figure8Container?.visibility = View.VISIBLE
                figure8View?.apply { darkMode = p.dark; accentColor = col; invalidate() }
                tvFigure8Hint?.text = "Medium accuracy — phone ko hawa mein Figure-8 (∞) ghumayein"
                tvFigure8Hint?.setTextColor(col)
            }
            else -> {
                suffix = "Low ✕"
                col = Color.parseColor("#EF4444")
                figure8Container?.visibility = View.VISIBLE
                figure8View?.apply { darkMode = p.dark; accentColor = col; invalidate() }
                tvFigure8Hint?.text = "Magnetic interference — metal se door hat kar Figure-8 (∞) ghumayein"
                tvFigure8Hint?.setTextColor(col)
            }
        }

        val sb = SpannableStringBuilder(prefix + suffix).apply {
            setSpan(ForegroundColorSpan(p.textSecondary), 0, prefix.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(ForegroundColorSpan(col), prefix.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), prefix.length, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        accTv.text = sb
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
            val x = event.values[0]; val y = event.values[1]; val z = event.values[2]
            lastMagFieldUt = sqrt(x * x + y * y + z * z)
            updateCompassAccuracyUi()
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
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            sensorReportedAcc = accuracy
            updateCompassAccuracyUi()
        }
    }

    private fun buildQiblaTab(): View {
        val p = pal()
        val qb = PrayerTimeEngine.qiblaBearingDegrees(prefs.lat, prefs.lng)
        val distKm = PrayerTimeEngine.distanceToKaabaKm(prefs.lat, prefs.lng)

        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(12), dp(16), dp(26))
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
            layoutParams = LinearLayout.LayoutParams(dp(264), dp(264)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, dp(18), 0, dp(12))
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
            textSize = 13.5f; gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(6))
        }
        tvQiblaAccuracy = accTv
        body.addView(accTv)

        /* Figure-8 Calibration Visual Card (Auto-shows on Medium/Low accuracy, hides on High!) */
        val f8Box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
        }
        val f8View = Figure8CalibrationView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(180), dp(82)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        val f8Hint = TextView(this).apply {
            textSize = 12f; gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD)
            setPadding(dp(6), dp(4), dp(6), 0)
        }
        f8Box.addView(f8View)
        f8Box.addView(f8Hint)
        figure8Container = f8Box
        figure8View = f8View
        tvFigure8Hint = f8Hint
        body.addView(f8Box)

        updateCompassAccuracyUi()
        startCompassSensors()
        scroll.addView(body)
        return scroll
    }

    /* ==================== OVERLAY SCREENS (PREDICTIVE BACK ANIMATED!) ==================== */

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

        val grp = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
        }
        val azanSub = if (!prefs.azanMasterEnabled) "OFF — Tap to enable Azan sound & alarm"
                      else "ON • Azan & Fajr Azan themes"
        grp.addView(makeSettingsRow(
            "Azan Theme",
            azanSub
        ) { pushOverlay("azan_theme", "Azan Theme") })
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

        /* Live Always-On Namaz Notification Switch (Salatuk Style — ON by Default) */
        val liveRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(14), dp(13))
        }
        val liveCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        liveCol.addView(TextView(this).apply {
            text = "Live Namaz Notification"
            textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        liveCol.addView(TextView(this).apply {
            text = if (prefs.liveNotificationEnabled) "ON — Pinned (+ elapsed / - last hour)" else "OFF — Tap to enable always-on status bar"
            textSize = 12f; setTextColor(p.textSecondary); setPadding(0, dp(2), dp(8), 0)
        })
        val liveSw = SwitchCompat(this).apply {
            isChecked = prefs.liveNotificationEnabled
            setOnCheckedChangeListener { _, chk ->
                prefs.liveNotificationEnabled = chk
                LiveWaqtService.sync(this@MainActivity)
                Toast.makeText(
                    this@MainActivity,
                    if (chk) "Live Namaz Notification ON" else "Live Namaz Notification OFF",
                    Toast.LENGTH_SHORT
                ).show()
                rebuildOpenOverlaysForTheme()
            }
        }
        liveRow.addView(liveCol)
        liveRow.addView(liveSw)
        liveRow.setOnClickListener { liveSw.toggle() }
        grp.addView(liveRow)
        grp.addView(makeDivider())

        val allPermsOk = isAllSetupComplete()
        grp.addView(makeSettingsRow(
            "App Permissions & Battery Setup",
            if (allPermsOk) "Setup Complete ✓ — Tap to review or adjust Battery Settings"
            else "Pending permissions ⚠ — Tap to complete step-by-step setup"
        ) {
            wizardInProgress = true
            wizardFromSettings = true
            wizardStatusHint = null
            showOrRefreshSetupWizard(fromSettings = true)
        })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "Test Full-Screen Azan Alarm",
            "Full-screen Azan popup, sound, DND & swipe dismiss preview karein"
        ) {
            val nowStr = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
            AzanPlaybackService.startAzan(this, "Fajr", nowStr, prefs.cityName)
        })
        grp.addView(makeDivider())

        grp.addView(makeSettingsRow(
            "About Hikmah Waqt",
            "v$APP_VERSION • Hikma Foundation • Cobra Golem Tech"
        ) { pushOverlay("about", "About Hikmah Waqt") })

        body.addView(grp)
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

    private fun requestGpsOnce() {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            locationPermLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            return
        }
        performOneShotGpsFetch()
    }

    @SuppressLint("MissingPermission")
    private fun performOneShotGpsFetch(silentIfGpsOff: Boolean = false) {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val gpsOn = lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
        val netOn = lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        if (!gpsOn && !netOn) {
            if (silentIfGpsOff) {
                Toast.makeText(this, "Location permission saved! GPS ON karke upar city pill se location sync kar sakte hain.", Toast.LENGTH_LONG).show()
                return
            }
            AlertDialog.Builder(this)
                .setTitle("Turn on Location")
                .setMessage("Phone ka Location abhi OFF hai. Settings mein ja kar Location ON karein aur wapas aakar 1-tap sync karein (ya neeche offline city chunein).")
                .setPositiveButton("Location Settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                }
                .setNegativeButton("Cancel") { _, _ -> pendingGpsMasjidLaunch = false }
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
                LiveWaqtService.sync(this)
                Toast.makeText(this, "Location synced: $resolved", Toast.LENGTH_SHORT).show()
                if (pendingGpsMasjidLaunch) {
                    pendingGpsMasjidLaunch = false
                    rebuildChrome()
                    renderActiveTab()
                    launchSunniMasjidOnGoogleMaps(useCityQuery = false)
                } else if (overlayTags.lastOrNull() == "location") {
                    popOverlayAnimated()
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
            LiveWaqtService.sync(this)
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



    /* ==================== AZAN THEME SETTINGS & GITHUB FETCHABLE AZANS ==================== */

    private fun buildAzanThemeBody(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(26))
        }

        /* Master ON/OFF Switch for ALL Azans */
        val masterCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            setPadding(dp(18), dp(15), dp(16), dp(15))
        }
        val mCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        mCol.addView(TextView(this).apply {
            text = "Azan Sound & Full-Screen Alarm"
            textSize = 15.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        mCol.addView(TextView(this).apply {
            text = if (prefs.azanMasterEnabled) "ON — Har Namaz ke waqt Azan bajegi" else "OFF — Sirf silent notification aayega"
            textSize = 12f; setTextColor(p.textSecondary); setPadding(0, dp(2), dp(8), 0)
        })
        val sw = SwitchCompat(this).apply {
            isChecked = prefs.azanMasterEnabled
            setOnCheckedChangeListener { _, chk ->
                prefs.azanMasterEnabled = chk
                rebuildOpenOverlaysForTheme()
            }
        }
        masterCard.addView(mCol)
        masterCard.addView(sw)
        masterCard.setOnClickListener { sw.toggle() }
        body.addView(masterCard)

        if (prefs.azanMasterEnabled) {
            body.addView(makeSectionHeading("Choose Azan Sound"))
            val grp = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            }

            val normName = AzanManager.formatSelectedLabel(prefs.selectedNormalAzan, isFajr = false)
            val fajrName = AzanManager.formatSelectedLabel(prefs.selectedFajrAzan, isFajr = true)

            grp.addView(makeSettingsRow("Azan (Zuhr, Asr, Maghrib, Isha)", "Selected: $normName") {
                pushOverlay("azan_normal", "Azan Sound")
            })
            grp.addView(makeDivider())
            grp.addView(makeSettingsRow("Fajr Azan", "Selected: $fajrName") {
                pushOverlay("azan_fajr", "Fajr Azan Sound")
            })
            body.addView(grp)

            body.addView(makeSectionHeading("Preview Full-Screen Alarm"))
            val testCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
            }
            testCard.addView(makeSettingsRow("Test Azan Alarm Screen", "Live preview of full-screen popup, audio & DND") {
                val nowStr = SimpleDateFormat("hh:mm a", Locale.US).format(Date())
                AzanPlaybackService.startAzan(this, "Zuhr", nowStr, prefs.cityName)
            })
            body.addView(testCard)
        }

        scroll.addView(body)
        return scroll
    }

    private fun fetchRemoteAzansAsync(forFajr: Boolean) {
        if (forFajr && loadingFajrAzans) return
        if (!forFajr && loadingNormalAzans) return
        if (forFajr) loadingFajrAzans = true else loadingNormalAzans = true

        Thread {
            val res = AzanManager.fetchRemoteAzans(forFajr)
            runOnUiThread {
                if (forFajr) {
                    loadingFajrAzans = false
                    remoteFajrAzans = res
                } else {
                    loadingNormalAzans = false
                    remoteNormalAzans = res
                }
                val topTag = overlayTags.lastOrNull()
                if ((forFajr && topTag == "azan_fajr") || (!forFajr && topTag == "azan_normal")) {
                    rebuildOpenOverlaysForTheme()
                }
            }
        }.start()
    }

    private fun buildAzanPickerBody(forFajr: Boolean): View {
        val p = pal()
        val cachedList = if (forFajr) remoteFajrAzans else remoteNormalAzans
        val isLoading = if (forFajr) loadingFajrAzans else loadingNormalAzans
        if (cachedList == null && !isLoading) {
            fetchRemoteAzansAsync(forFajr)
        }

        val selectedId = if (forFajr) prefs.selectedFajrAzan else prefs.selectedNormalAzan
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(28))
        }

        /* 1. Built-in Default Azan Card (Always Offline, Cannot Be Deleted!) */
        val defCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            val defSel = (selectedId == AzanManager.DEFAULT_ID)
            background = WaqtTheme.roundedBox(if (defSel) p.activeRowBg else p.surface, dp(16).toFloat(),
                if (defSel) p.accent else p.divider, dp(1))
            setPadding(dp(14), dp(14), dp(12), dp(14))
            setOnClickListener {
                if (forFajr) prefs.selectedFajrAzan = AzanManager.DEFAULT_ID
                else prefs.selectedNormalAzan = AzanManager.DEFAULT_ID
                rebuildOpenOverlaysForTheme()
            }
        }
        val defPlaying = AzanManager.isPreviewing(AzanManager.DEFAULT_ID)
        defCard.addView(makeActionPill(if (defPlaying) "❚❚" else "▶", filled = defPlaying) {
            AzanManager.togglePreview(this, AzanManager.DEFAULT_ID, forFajr) {
                runOnUiThread { rebuildOpenOverlaysForTheme() }
            }
        })
        val defCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        defCol.addView(TextView(this).apply {
            text = if (forFajr) "Default Fajr Azan" else "Default Azan"
            textSize = 15f; setTypeface(null, Typeface.BOLD)
            setTextColor(if (selectedId == AzanManager.DEFAULT_ID) p.accent else p.textPrimary)
        })
        val hasRaw = AzanManager.getBundledDefaultRawId(this, forFajr) != 0
        defCol.addView(TextView(this).apply {
            text = if (hasRaw) "Bundled Offline • Always available" else "System Default Tone (Built-in)"
            textSize = 11.5f; setTextColor(p.textSecondary)
        })
        defCard.addView(defCol)
        if (selectedId == AzanManager.DEFAULT_ID) {
            defCard.addView(TextView(this).apply {
                text = "✓"; textSize = 18f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                setPadding(dp(6), 0, dp(4), 0)
            })
        }
        body.addView(defCard)

        /* 2. Extra Downloadable Azans from GitHub (hikmah-waqt/azan-sound/) */
        val hdrRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(16), dp(2), dp(8))
        }
        hdrRow.addView(TextView(this).apply {
            text = "More Azan Sounds (GitHub)"
            textSize = 14.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        hdrRow.addView(makeActionPill("Refresh", filled = false) {
            if (forFajr) remoteFajrAzans = null else remoteNormalAzans = null
            fetchRemoteAzansAsync(forFajr)
            rebuildOpenOverlaysForTheme()
        })
        body.addView(hdrRow)

        when {
            isLoading -> {
                body.addView(ProgressBar(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(22), 0, dp(8))
                    }
                })
                body.addView(makeEmptyMsg("Fetching Azan sounds from GitHub..."))
            }
            cachedList.isNullOrEmpty() -> {
                body.addView(makeEmptyMsg("Abhi koi extra ${if (forFajr) "Fajr " else ""}Azan sound upload nahi hua hai.\nDefault Azan bina internet ke ready hai."))
            }
            else -> {
                val listCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = WaqtTheme.roundedBox(p.surface, dp(16).toFloat(), p.divider, dp(1))
                }
                cachedList.forEachIndexed { idx, item ->
                    val downloaded = AzanManager.isDownloaded(this, item.storageKey)
                    val isDlNow = downloadingAzans.contains(item.storageKey)
                    val isSel = downloaded && (selectedId == item.storageKey)
                    val isPlay = AzanManager.isPreviewing(item.storageKey)

                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        if (isSel) setBackgroundColor(p.activeRowBg)
                        setPadding(dp(12), dp(12), dp(10), dp(12))
                        setOnClickListener {
                            if (downloaded) {
                                if (forFajr) prefs.selectedFajrAzan = item.storageKey
                                else prefs.selectedNormalAzan = item.storageKey
                                rebuildOpenOverlaysForTheme()
                            } else if (!isDlNow) {
                                Toast.makeText(this@MainActivity, "Tap Download first to use offline", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }

                    if (downloaded) {
                        row.addView(makeActionPill(if (isPlay) "❚❚" else "▶", filled = isPlay) {
                            AzanManager.togglePreview(this, item.storageKey, forFajr) {
                                runOnUiThread { rebuildOpenOverlaysForTheme() }
                            }
                        })
                    }

                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(if (downloaded) dp(10) else dp(4), 0, dp(8), 0)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    col.addView(TextView(this).apply {
                        text = item.displayName
                        textSize = 14.5f; setTypeface(null, Typeface.BOLD)
                        setTextColor(if (isSel) p.accent else p.textPrimary)
                    })
                    col.addView(TextView(this).apply {
                        text = when {
                            isDlNow -> "Downloading..."
                            downloaded -> "Downloaded • Tap to select"
                            else -> "${item.sizeLabel()} • Tap Download for offline use"
                        }
                        textSize = 11.5f; setTextColor(p.textSecondary)
                    })
                    row.addView(col)

                    if (downloaded) {
                        if (isSel) {
                            row.addView(TextView(this).apply {
                                text = "✓"; textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                                setPadding(dp(4), 0, dp(6), 0)
                            })
                        }
                        val delBtn = FrameLayout(this).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                            setOnClickListener {
                                AzanManager.deleteDownloaded(this@MainActivity, item.storageKey, forFajr)
                                Toast.makeText(this@MainActivity, "Deleted from phone", Toast.LENGTH_SHORT).show()
                                rebuildOpenOverlaysForTheme()
                            }
                        }
                        delBtn.addView(WaqtIconView(this, WaqtIconType.CLOSE, p.textSecondary).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
                        })
                        row.addView(delBtn)
                    } else {
                        row.addView(makeActionPill(if (isDlNow) "..." else "Download", filled = !isDlNow) {
                            if (isDlNow) return@makeActionPill
                            downloadingAzans.add(item.storageKey)
                            rebuildOpenOverlaysForTheme()
                            Thread {
                                val ok = AzanManager.downloadAzan(this, item)
                                runOnUiThread {
                                    downloadingAzans.remove(item.storageKey)
                                    Toast.makeText(
                                        this,
                                        if (ok) "Downloaded '${item.displayName}'" else "Download failed",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    rebuildOpenOverlaysForTheme()
                                }
                            }.start()
                        })
                    }

                    listCard.addView(row)
                    if (idx < cachedList.lastIndex) listCard.addView(makeDivider())
                }
                body.addView(listCard)
            }
        }

        scroll.addView(body)
        return scroll
    }

    private fun canDrawOverlaysCompat(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) Settings.canDrawOverlays(this) else true
    }

    private fun openOverlayPermissionSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        openAppBatterySettings()
    }

    /* ==================== GUIDED STEP-BY-STEP PERMISSION WIZARD ==================== */

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun hasNotifPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    private fun hasExactAlarmPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.canScheduleExactAlarms() ?: true
        } else true
    }

    private fun isBatteryUnrestricted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(packageName)
    }

    /* Step completion checks (Battery is exception step: completes if Unrestricted OR clicked once!) */
    private fun isStep1LocationDone(): Boolean = hasLocationPermission()
    private fun isStep2NotifDone(): Boolean = hasNotifPermission()
    private fun isStep3OverlayDone(): Boolean = canDrawOverlaysCompat()
    private fun isStep4ExactAlarmDone(): Boolean = hasExactAlarmPermission()
    private fun isStep5BatteryDone(): Boolean = isBatteryUnrestricted() || prefs.batteryStepCompleted

    private fun isAllSetupComplete(): Boolean {
        return isStep1LocationDone() &&
               isStep2NotifDone() &&
               isStep3OverlayDone() &&
               isStep4ExactAlarmDone() &&
               isStep5BatteryDone()
    }

    @SuppressLint("BatteryLife")
    private fun openBatteryAllowPopup() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
                return
            } catch (_: Exception) {}
        }
        openAppBatterySettings()
    }

    private fun openAppBatterySettings() {
        try {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            }
            startActivity(intent)
        } catch (_: Exception) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }
            } catch (_: Exception) {
                Toast.makeText(this, "Open Phone Settings → Apps → Hikmah Waqt → Battery → Unrestricted", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun openExactAlarmSettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {
                openAppBatterySettings()
            }
        }
    }

    private fun openAppNotificationSettings() {
        try {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            }
            startActivity(intent)
        } catch (_: Exception) {
            openAppBatterySettings()
        }
    }

    private data class WizardStep(
        val id: String,
        val title: String,
        val desc: String,
        val btnLabel: String,
        val done: Boolean,
        val isBatteryException: Boolean = false,
        val onAction: () -> Unit
    )

    private fun showOrRefreshSetupWizard(fromSettings: Boolean) {
        /* Dismiss any stale instance so UI reflects fresh live permission state */
        try { activeWizardDialog?.dismiss() } catch (_: Exception) {}
        activeWizardDialog = null

        /* If location was already granted earlier on first launch, sync GPS once automatically */
        if (hasLocationPermission() && !prefs.initialLocationDone) {
            prefs.initialLocationDone = true
            performOneShotGpsFetch(silentIfGpsOff = true)
        }

        val steps = mutableListOf<WizardStep>()

        /* STEP 1: Location (First time fetch & save area) */
        steps.add(WizardStep(
            id = "loc",
            title = "Location & Area Sync",
            desc = "Pehli baar aapke ilaqe ka sahi Namaz waqt set karne ke liye Allow karein (har baar GPS on rakhne ki zaroorat nahi).",
            btnLabel = "1. Allow Location",
            done = isStep1LocationDone(),
            onAction = {
                wizardStatusHint = null
                locationPermLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
        ))

        /* STEP 2: Notifications (Android 13+) */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            steps.add(WizardStep(
                id = "notif",
                title = "Namaz Notifications",
                desc = "Live Namaz timer aur har waqt ki Azan alert dikhane ke liye Allow karein.",
                btnLabel = "Allow Notifications",
                done = isStep2NotifDone(),
                onAction = {
                    wizardStatusHint = null
                    if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        /* First request opens popup; if permanently denied, also works cleanly */
                        notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            ))
        }

        /* STEP 3: Display Over Other Apps (Full-Screen Azan Popup) */
        steps.add(WizardStep(
            id = "overlay",
            title = "Display Over Other Apps",
            desc = "Azan ke waqt full-screen popup dikhane ke liye Settings mein 'Hikmah Waqt' ko ON karke Back aayein.",
            btnLabel = "Allow Display Over Apps",
            done = isStep3OverlayDone(),
            onAction = {
                wizardStatusHint = "Settings mein 'Hikmah Waqt' ON karke wapas aayein — next step khud khul jayega."
                openOverlayPermissionSettings()
            }
        ))

        /* STEP 4: Exact Namaz Alarms (Android 12+) */
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            steps.add(WizardStep(
                id = "alarm",
                title = "Exact Namaz Alarms",
                desc = "Bilkul sahi minute par Azan bajne ke liye 'Alarms & reminders' ON karke Back aayein.",
                btnLabel = "Allow Exact Alarms",
                done = isStep4ExactAlarmDone(),
                onAction = {
                    wizardStatusHint = "Settings mein 'Allow setting alarms' ON karke wapas aayein."
                    openExactAlarmSettings()
                }
            ))
        }

        /* STEP 5 (EXCEPTION STEP): Background & Unrestricted Battery */
        steps.add(WizardStep(
            id = "battery",
            title = "Background & Battery (Unrestricted)",
            desc = "Background mein Azan bina ruke chalne ke liye Allow karein (ya App Info → Battery → Unrestricted select karein).",
            btnLabel = "Allow Background / Battery",
            done = isStep5BatteryDone(),
            isBatteryException = true,
            onAction = {
                /* Exception rule: Because OEM battery unrestricted cannot always be detected reliably,
                 * mark battery step visited once clicked so wizard completes smoothly on return! */
                prefs.batteryStepCompleted = true
                wizardStatusHint = null
                if (!isBatteryUnrestricted()) {
                    openBatteryAllowPopup()
                } else {
                    openAppBatterySettings()
                }
            }
        ))

        val currentIdx = steps.indexOfFirst { !it.done }
        val allDone = (currentIdx == -1)

        if (allDone) {
            prefs.bgSetupPrompted = true
            PrayerAlarmScheduler.scheduleAllForToday(this)
            LiveWaqtService.sync(this)
            if (!fromSettings) {
                wizardInProgress = false
                Toast.makeText(this, "MashaAllah! Hikmah Waqt setup complete ✓", Toast.LENGTH_LONG).show()
                return
            }
        }

        val p = pal()
        val cardBg = if (p.dark) p.surfaceElevated else Color.WHITE
        val dlg = AlertDialog.Builder(this).create()
        dlg.setCancelable(fromSettings)
        dlg.setCanceledOnTouchOutside(fromSettings)

        val outerScroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = WaqtTheme.roundedBox(cardBg, dp(22).toFloat(), p.divider, dp(1))
            setPadding(dp(18), dp(18), dp(18), dp(14))
        }

        val doneCount = steps.count { it.done }
        card.addView(TextView(this).apply {
            text = if (allDone) "All Permissions Active ✓" else "Quick Setup  ($doneCount / ${steps.size})"
            textSize = 18.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        card.addView(TextView(this).apply {
            text = if (allDone) {
                "Saari permissions set ho chuki hain! Agar kisi phone par background battery check karna ho to neeche Battery Settings khol sakte hain."
            } else {
                "Ek-ek karke neeche diye gaye green button ko allow karein — har step complete hote hi agla step khud unlock ho jayega."
            }
            textSize = 12.5f; setTextColor(p.textSecondary)
            setLineSpacing(dp(2).toFloat(), 1f); setPadding(0, dp(5), 0, dp(12))
        })

        /* Gentle status hint if user came back without granting current step */
        val hintTxt = wizardStatusHint
        if (!allDone && !hintTxt.isNullOrBlank()) {
            card.addView(TextView(this).apply {
                text = "⚠ $hintTxt"
                textSize = 11.5f; setTypeface(null, Typeface.BOLD)
                setTextColor(p.warnText)
                background = WaqtTheme.roundedBox(p.warnBg, dp(10).toFloat())
                setPadding(dp(12), dp(8), dp(12), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(10)) }
            })
        }

        /* Render Step-by-Step Checklist Cards */
        steps.forEachIndexed { idx, step ->
            val isCurrent = (idx == currentIdx)
            val isLocked = (!step.done && !isCurrent)

            val stepBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                val boxFill = when {
                    step.done -> p.activeRowBg
                    isCurrent -> p.surface
                    else -> Color.TRANSPARENT
                }
                val strokeCol = when {
                    isCurrent -> p.accent
                    step.done -> p.divider
                    else -> p.divider
                }
                background = WaqtTheme.roundedBox(boxFill, dp(14).toFloat(), strokeCol, dp(if (isCurrent) 2 else 1))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                alpha = if (isLocked) 0.48f else 1f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, 0, dp(8)) }
            }

            val topLine = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            val badge = TextView(this).apply {
                text = if (step.done) "✓" else "${idx + 1}"
                textSize = 12f; includeFontPadding = false; gravity = Gravity.CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(if (step.done || isCurrent) p.primaryBtnText else p.textSecondary)
                background = WaqtTheme.roundedBox(
                    when {
                        step.done -> Color.parseColor("#16A34A")
                        isCurrent -> p.primaryBtnBg
                        else -> p.surfaceElevated
                    },
                    dp(12).toFloat()
                )
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { setMargins(0, 0, dp(10), 0) }
            }
            topLine.addView(badge)
            topLine.addView(TextView(this).apply {
                text = step.title
                textSize = 14f; setTypeface(null, Typeface.BOLD)
                setTextColor(if (step.done || isCurrent) p.textPrimary else p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (step.done) {
                topLine.addView(TextView(this).apply {
                    text = "Done"
                    textSize = 11.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.accent)
                })
            } else if (isLocked) {
                topLine.addView(TextView(this).apply {
                    text = "Waiting"
                    textSize = 11f; setTextColor(p.textSecondary)
                })
            }
            stepBox.addView(topLine)

            /* Only the CURRENT active step expands with description + bright green Action Button! */
            if (isCurrent) {
                stepBox.addView(TextView(this).apply {
                    text = step.desc
                    textSize = 12f; setTextColor(p.textSecondary)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(dp(34), dp(6), 0, dp(10))
                })
                stepBox.addView(TextView(this).apply {
                    text = "Step ${idx + 1}: ${step.btnLabel.removePrefix("1. ")}"
                    textSize = 13.5f; includeFontPadding = false
                    setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
                    setTextColor(p.primaryBtnText)
                    background = WaqtTheme.roundedBox(p.primaryBtnBg, dp(18).toFloat())
                    setPadding(dp(14), dp(11), dp(14), dp(11))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    setOnClickListener {
                        wizardInProgress = true
                        step.onAction()
                    }
                })
                if (step.isBatteryException) {
                    /* Optional manual Battery Settings button right below for Samsung/Xiaomi users */
                    stepBox.addView(TextView(this).apply {
                        text = "Open App Info → Battery → Unrestricted"
                        textSize = 12f; includeFontPadding = false
                        setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
                        setTextColor(p.accent)
                        background = WaqtTheme.roundedBox(Color.TRANSPARENT, dp(16).toFloat(), p.outlineStroke, dp(1))
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, dp(7), 0, 0) }
                        setOnClickListener {
                            prefs.batteryStepCompleted = true
                            wizardInProgress = true
                            wizardStatusHint = null
                            openAppBatterySettings()
                        }
                    })
                } else if (step.id == "notif") {
                    /* Fallback button in case user previously pressed "Don't allow" twice on Android 13+ */
                    stepBox.addView(TextView(this).apply {
                        text = "Open Notification Settings"
                        textSize = 11.5f; gravity = Gravity.CENTER
                        setTextColor(p.accent)
                        setPadding(0, dp(8), 0, dp(2))
                        setOnClickListener { openAppNotificationSettings() }
                    })
                }
            }
            card.addView(stepBox)
        }

        /* When opened from Settings (and all done), always offer direct Battery Settings tweak button */
        if (allDone && fromSettings) {
            card.addView(TextView(this).apply {
                text = "Open Battery Settings (Battery → Unrestricted)"
                textSize = 13f; includeFontPadding = false
                setTypeface(null, Typeface.BOLD); gravity = Gravity.CENTER
                setTextColor(p.accent)
                background = WaqtTheme.roundedBox(Color.TRANSPARENT, dp(18).toFloat(), p.outlineStroke, dp(1))
                setPadding(dp(14), dp(11), dp(14), dp(11))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(4), 0, dp(6)) }
                setOnClickListener { openAppBatterySettings() }
            })
        }

        /* Bottom Row: Close (if complete or from Settings) / Skip for now (subtle fallback) */
        val footRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        footRow.addView(TextView(this).apply {
            text = if (allDone || fromSettings) "Done" else "Later"
            textSize = 13f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(if (allDone) p.accent else p.textSecondary)
            setPadding(dp(14), dp(8), dp(8), dp(4))
            setOnClickListener {
                wizardInProgress = false
                if (!fromSettings && !allDone) {
                    wizardDismissedThisSession = true
                }
                dlg.dismiss()
                activeWizardDialog = null
            }
        })
        card.addView(footRow)

        outerScroll.addView(card)
        dlg.setView(outerScroll)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        activeWizardDialog = dlg
        dlg.show()
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(this, "No app found to open link", Toast.LENGTH_SHORT).show()
        }
    }
}

