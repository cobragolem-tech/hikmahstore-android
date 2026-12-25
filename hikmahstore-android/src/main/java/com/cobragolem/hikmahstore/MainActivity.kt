package com.cobragolem.hikmahstore

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.*
import android.view.animation.DecelerateInterpolator
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.max
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private companion object {
        const val PREFS = "hikmah_store_prefs"
        const val KEY_THEME = "theme_mode" // 0=dark, 1=light
        const val KEY_RECENT = "recent_searches"
        const val REPO_URL = "https://github.com/cobragolem-tech/hikmahstore-android"
        const val WEB_URL = "https://cobragolem.in"
        const val STORE_BUILD_VERSION = "1.2.1"
        const val STORE_VERSION_CODE = 4
    }

    private var darkMode = true
    private var activeTab = 0       // 0=Apps, 1=Search, 2=Updates, 3=About
    private var settingsPage = 0    // 0=None (Main Tabs), 1=Settings, 2=Appearance
    private var selectedCategory = "All"
    private var searchQuery = ""
    private var isRefreshingCatalog = false
    private var catalog: StoreCatalog = CatalogRepository.parseCatalog("""{"apps":[]}""")

    private val activeDownloads = mutableMapOf<String, Int>()
    private val bitmapCache = mutableMapOf<String, Bitmap>()

    private var currentSwipeRefresh: SwipeRefreshLayout? = null
    private var openSheetDialog: BottomSheetDialog? = null
    private var openSheetAppId: String? = null
    private var openSheetProgressBar: ProgressBar? = null
    private var openSheetProgressLbl: TextView? = null
    private var openSheetActionBox: LinearLayout? = null

    private lateinit var outerStack: FrameLayout
    private lateinit var mainShellLayout: LinearLayout
    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var bottomNav: LinearLayout
    private val overlayViews = mutableListOf<View>()
    private val overlayDimViews = mutableListOf<View>()
    private var backCallback: OnBackPressedCallback? = null

    private fun pal(): StorePalette = if (darkMode) StoreTheme.DARK else StoreTheme.LIGHT
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        darkMode = prefs.getInt(KEY_THEME, 0) == 0
        catalog = CatalogRepository.loadCachedOrEmpty(this)

        val cb = object : OnBackPressedCallback(false) {
            override fun handleOnBackStarted(backEvent: BackEventCompat) {
                /* Prepare top overlay for interactive iOS-style slide-back */
                val top = overlayViews.lastOrNull() ?: return
                top.animate().cancel()
            }

            override fun handleOnBackProgressed(backEvent: BackEventCompat) {
                val top = overlayViews.lastOrNull() ?: return
                val dim = overlayDimViews.lastOrNull()
                val under = if (overlayViews.size >= 2) overlayViews[overlayViews.size - 2] else mainShellLayout
                val w = outerStack.width.coerceAtLeast(1).toFloat()
                val prog = backEvent.progress.coerceIn(0f, 1f)

                /* Smooth real-time edge swipe: top slides right, underlying screen glides from -18% -> 0% */
                top.translationX = w * prog * 0.88f
                val sc = 1f - (prog * 0.03f)
                top.scaleX = sc
                top.scaleY = sc
                under.translationX = -w * 0.18f * (1f - prog)
                dim?.alpha = 0.45f * (1f - prog)
            }

            override fun handleOnBackCancelled() {
                val top = overlayViews.lastOrNull() ?: return
                val dim = overlayDimViews.lastOrNull()
                val under = if (overlayViews.size >= 2) overlayViews[overlayViews.size - 2] else mainShellLayout
                val w = outerStack.width.coerceAtLeast(1).toFloat()

                top.animate()
                    .translationX(0f).scaleX(1f).scaleY(1f)
                    .setDuration(180L).setInterpolator(DecelerateInterpolator()).start()
                under.animate()
                    .translationX(-w * 0.18f)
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
        renderCurrentScreen()
        /* Always auto-refresh fresh catalog from GitHub whenever app launches! */
        refreshCatalogAsync(silent = true, showSpinner = true)
    }

    override fun onResume() {
        super.onResume()
        if (settingsPage == 0) {
            rebuildChrome()
            renderCurrentScreen()
        }
    }

    private fun refreshCatalogAsync(silent: Boolean, showSpinner: Boolean) {
        if (isRefreshingCatalog) return
        isRefreshingCatalog = true
        if (showSpinner) {
            currentSwipeRefresh?.post { currentSwipeRefresh?.isRefreshing = true }
        }
        Thread {
            val remote = CatalogRepository.fetchRemoteCatalog(this)
            runOnUiThread {
                isRefreshingCatalog = false
                currentSwipeRefresh?.isRefreshing = false
                if (remote != null) {
                    catalog = remote
                    rebuildChrome()
                    renderCurrentScreen()
                    if (!silent) Toast.makeText(this, "Catalog updated", Toast.LENGTH_SHORT).show()
                } else if (!silent) {
                    Toast.makeText(this, "Unable to reach GitHub — showing cached data", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /* ==================== MAIN SHELL ==================== */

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
        rootLayout = mainShellLayout

        topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(14), dp(10))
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

    private fun buildOverlayPageContainer(title: String, bodyView: View): LinearLayout {
        val p = pal()
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
            elevation = dp(12).toFloat()
            isClickable = true
            isFocusable = true
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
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
        backBtn.addView(MaterialIconView(this, MaterialIconType.ARROW_BACK, p.textPrimary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
        })
        hdr.addView(backBtn)
        hdr.addView(TextView(this).apply {
            text = title
            textSize = 19f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        })
        page.addView(hdr)
        page.addView(makeDivider())
        bodyView.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        page.addView(bodyView)
        return page
    }

    private fun pushOverlayPage(pageLevel: Int, title: String, bodyView: View) {
        val under = overlayViews.lastOrNull() ?: mainShellLayout
        val dim = View(this).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        val page = buildOverlayPageContainer(title, bodyView)
        val w = outerStack.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()

        page.translationX = w
        outerStack.addView(dim)
        outerStack.addView(page)
        overlayDimViews.add(dim)
        overlayViews.add(page)
        settingsPage = pageLevel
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
        settingsPage = overlayViews.size
        syncBackCallbackEnabled()

        val interp = DecelerateInterpolator(1.5f)
        under.animate().translationX(0f).setDuration(210L).setInterpolator(interp).start()
        dim?.animate()?.alpha(0f)?.setDuration(210L)?.withEndAction {
            outerStack.removeView(dim)
        }?.start()
        top.animate().translationX(w).scaleX(1f).scaleY(1f).setDuration(210L).setInterpolator(interp).withEndAction {
            outerStack.removeView(top)
            applySystemBars()
            if (settingsPage == 0) {
                rebuildChrome()
            }
        }.start()
    }

    private fun rebuildOpenOverlaysForTheme() {
        val count = overlayViews.size
        if (count == 0) return
        val w = outerStack.width.takeIf { it > 0 }?.toFloat() ?: resources.displayMetrics.widthPixels.toFloat()
        for (v in overlayViews) outerStack.removeView(v)
        for (d in overlayDimViews) outerStack.removeView(d)
        overlayViews.clear()
        overlayDimViews.clear()

        mainShellLayout.translationX = -w * 0.18f
        if (count >= 1) {
            val d1 = View(this).apply {
                setBackgroundColor(Color.BLACK); alpha = 0.45f
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val p1 = buildOverlayPageContainer("Settings", buildSettingsScreen())
            if (count >= 2) p1.translationX = -w * 0.18f
            outerStack.addView(d1); outerStack.addView(p1)
            overlayDimViews.add(d1); overlayViews.add(p1)
        }
        if (count >= 2) {
            val d2 = View(this).apply {
                setBackgroundColor(Color.BLACK); alpha = 0.45f
                layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            }
            val p2 = buildOverlayPageContainer("Appearance", buildAppearanceScreen())
            outerStack.addView(d2); outerStack.addView(p2)
            overlayDimViews.add(d2); overlayViews.add(p2)
        }
        syncBackCallbackEnabled()
    }

    private fun applySystemBars() {
        val p = pal()
        window.statusBarColor = p.bg
        window.navigationBarColor = if (settingsPage == 0) p.navBg else p.bg
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = !p.dark
        controller.isAppearanceLightNavigationBars = !p.dark
    }

    private fun countPendingUpdates(): Int {
        var cnt = 0
        for (app in catalog.apps) {
            if (!app.isAvailable()) continue
            val meta = ApkInstaller.getInstalledMeta(this, app.packageName, app.versionCode)
            if (meta.state == InstallState.UPDATE_AVAILABLE) cnt++
        }
        val self = catalog.selfUpdate
        if (self != null && self.versionCode > STORE_VERSION_CODE) cnt++
        return cnt
    }

    private fun makeCircleIconButton(
        iconType: MaterialIconType,
        badgeCount: Int = 0,
        marginEndDp: Int = 8,
        onClick: () -> Unit
    ): FrameLayout {
        val p = pal()
        val wrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                setMargins(0, 0, dp(marginEndDp), 0)
            }
            background = StoreTheme.roundedBox(p.surface, dp(19).toFloat())
            setOnClickListener { onClick() }
        }
        val icon = MaterialIconView(this, iconType, p.textPrimary, filled = false).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        }
        wrap.addView(icon)

        if (badgeCount > 0) {
            val badge = TextView(this).apply {
                text = if (badgeCount > 9) "9+" else badgeCount.toString()
                textSize = 9.5f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.primaryBtnText)
                gravity = Gravity.CENTER
                background = StoreTheme.roundedBox(p.primaryBtnBg, dp(8).toFloat())
                layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP or Gravity.END).apply {
                    setMargins(0, dp(1), dp(1), 0)
                }
            }
            wrap.addView(badge)
        }
        return wrap
    }

    private fun rebuildChrome() {
        val p = pal()
        applySystemBars()
        rootLayout.setBackgroundColor(p.bg)
        topBar.setBackgroundColor(p.bg)
        bottomNav.setBackgroundColor(p.navBg)
        topBar.removeAllViews()

        syncBackCallbackEnabled()

        /* Main Store Top Bar (Download + Sun/Moon + 3 Horizontal Lines for Settings — NO CG avatar!) */
        bottomNav.visibility = View.VISIBLE
        topBar.visibility = if (activeTab == 1) View.GONE else View.VISIBLE

        val storeIcon = StoreLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
        }
        val storeTitle = TextView(this).apply {
            text = "Hikmah Store"
            textSize = 18.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(dp(10), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val pendingUp = countPendingUpdates()
        val btnUpd = makeCircleIconButton(MaterialIconType.DOWNLOAD_TRAY, pendingUp, 8) {
            switchTab(2)
        }
        val btnTheme = makeCircleIconButton(
            if (darkMode) MaterialIconType.THEME_SUN else MaterialIconType.THEME_MOON,
            0, 8
        ) {
            setDarkTheme(!darkMode)
        }
        val btnMenu = makeCircleIconButton(MaterialIconType.MENU_LINES, 0, 0) {
            pushOverlayPage(1, "Settings", buildSettingsScreen())
        }

        topBar.addView(storeIcon)
        topBar.addView(storeTitle)
        topBar.addView(btnUpd)
        topBar.addView(btnTheme)
        topBar.addView(btnMenu)

        /* Bottom Navigation Bar (Apps • Search • Updates • About — Zero Duplication!) */
        bottomNav.removeAllViews()
        val tabs = listOf(
            Triple(MaterialIconType.APPS, "Apps", 0),
            Triple(MaterialIconType.SEARCH, "Search", 1),
            Triple(MaterialIconType.UPDATES, "Updates", 2),
            Triple(MaterialIconType.INFO_CIRCLE, "About", 3)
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
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(30)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                background = if (active) StoreTheme.roundedBox(p.navActivePill, dp(15).toFloat()) else null
            }
            pill.addView(MaterialIconView(
                this, iconType,
                if (active) p.navActiveIcon else p.navIdleIcon,
                filled = active
            ).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            })

            if (idx == 2 && pendingUp > 0 && !active) {
                pill.addView(View(this).apply {
                    background = StoreTheme.roundedBox(p.accentBlue, dp(4).toFloat())
                    layoutParams = FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP or Gravity.END).apply {
                        setMargins(0, dp(3), dp(14), 0)
                    }
                })
            }

            val lblTv = TextView(this).apply {
                text = label
                textSize = 11.5f
                includeFontPadding = false
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                maxLines = 1
                setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(if (active) p.accentBlue else p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setMargins(0, dp(5), 0, 0)
                }
            }

            item.addView(pill)
            item.addView(lblTv)
            bottomNav.addView(item)
        }
    }

    private fun switchTab(idx: Int) {
        activeTab = idx
        settingsPage = 0
        rebuildChrome()
        renderCurrentScreen()
    }

    private fun setDarkTheme(enableDark: Boolean) {
        if (darkMode == enableDark) return
        darkMode = enableDark
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_THEME, if (darkMode) 0 else 1).apply()
        rebuildChrome()
        renderCurrentScreen()
        rebuildOpenOverlaysForTheme()
    }

    private fun renderCurrentScreen() {
        currentSwipeRefresh = null
        contentContainer.removeAllViews()
        syncBackCallbackEnabled()
        when (activeTab) {
            0 -> contentContainer.addView(buildAppsHomeTab())
            1 -> contentContainer.addView(buildSearchTab())
            2 -> contentContainer.addView(buildUpdatesTab())
            3 -> contentContainer.addView(buildAboutTab())
        }
    }

    private fun wrapWithSwipeRefresh(child: View): SwipeRefreshLayout {
        val p = pal()
        val srl = SwipeRefreshLayout(this).apply {
            setColorSchemeColors(p.accentBlue, Color.parseColor("#1E88E5"))
            setProgressBackgroundColorSchemeColor(if (p.dark) p.surfaceElevated else Color.WHITE)
            isRefreshing = isRefreshingCatalog
            setOnRefreshListener {
                refreshCatalogAsync(silent = false, showSpinner = true)
            }
        }
        srl.addView(child)
        currentSwipeRefresh = srl
        return srl
    }

    /* ==================== DYNAMIC APP ICON LOADER (FETCHES FROM APP'S GITHUB FOLDER!) ==================== */

    private fun loadDiskCachedIcon(appId: String): Bitmap? {
        val f = File(File(cacheDir, "icons"), "$appId.png")
        if (!f.exists()) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null }
    }

    private fun saveDiskCachedIcon(appId: String, bytes: ByteArray) {
        try {
            val dir = File(cacheDir, "icons")
            if (!dir.exists()) dir.mkdirs()
            FileOutputStream(File(dir, "$appId.png")).use { it.write(bytes) }
        } catch (_: Exception) {}
    }

    private fun buildAppIconView(app: StoreAppItem, sizeDp: Int): View {
        val p = pal()
        val px = dp(sizeDp)
        val radius = dp((sizeDp * 0.22f).roundToInt()).toFloat()

        val box = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(px, px)
            background = StoreTheme.roundedBox(p.surfaceElevated, radius)
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, radius)
                }
            }
        }

        val placeholder = TextView(this).apply {
            text = app.name.firstOrNull()?.uppercase() ?: "H"
            textSize = (sizeDp * 0.36f)
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accentBlue)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val iv = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        box.addView(placeholder)
        box.addView(iv)

        /* 1. Instant memory cache */
        val memBmp = bitmapCache[app.iconUrl]
        if (memBmp != null) {
            iv.setImageBitmap(memBmp)
            placeholder.visibility = View.GONE
            return box
        }

        /* 2. Instant disk cache OR real installed APK launcher icon while fetching latest from GitHub */
        val diskBmp = loadDiskCachedIcon(app.id)
        if (diskBmp != null) {
            bitmapCache[app.iconUrl] = diskBmp
            iv.setImageBitmap(diskBmp)
            placeholder.visibility = View.GONE
        } else if (app.packageName.isNotBlank()) {
            try {
                val installedIcon = packageManager.getApplicationIcon(app.packageName)
                iv.setImageDrawable(installedIcon)
                placeholder.visibility = View.GONE
            } catch (_: Exception) {}
        }

        /* 3. Fetch live original icon directly from app's GitHub folder (iconUrl) */
        if (app.iconUrl.isNotBlank()) {
            val tagUrl = app.iconUrl
            iv.tag = tagUrl
            Thread {
                try {
                    val conn = (URL(tagUrl).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 10000
                        instanceFollowRedirects = true
                        setRequestProperty("User-Agent", "HikmahStore-Android/1.2")
                    }
                    if (conn.responseCode in 200..299) {
                        val bytes = conn.inputStream.use { it.readBytes() }
                        conn.disconnect()
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) {
                            bitmapCache[tagUrl] = bmp
                            saveDiskCachedIcon(app.id, bytes)
                            runOnUiThread {
                                if (iv.tag == tagUrl) {
                                    iv.setImageBitmap(bmp)
                                    placeholder.visibility = View.GONE
                                }
                            }
                        }
                    } else {
                        conn.disconnect()
                    }
                } catch (_: Exception) {}
            }.start()
        }
        return box
    }

    /* ==================== TAB 0: APPS HOME (PULL-TO-REFRESH, NO REFRESH BUTTON, NO FAKE APPS) ==================== */

    private fun buildAppsHomeTab(): View {
        val p = pal()
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            isFillViewport = true
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }

        /* Dynamic category chips — only displayed when multiple categories exist in catalog.json */
        val distinctCats = catalog.apps.map { it.category }.filter { it.isNotBlank() }.distinct()
        if (distinctCats.size > 1) {
            if (selectedCategory != "All" && distinctCats.none { it.equals(selectedCategory, ignoreCase = true) }) {
                selectedCategory = "All"
            }
            val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
            val chipRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(14), dp(4), dp(14), dp(10))
            }
            val allCats = listOf("All") + distinctCats
            for (cat in allCats) {
                val active = (cat == selectedCategory)
                chipRow.addView(TextView(this).apply {
                    text = cat
                    textSize = 13f
                    includeFontPadding = false
                    setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(if (active) p.chipActiveText else p.textPrimary)
                    setPadding(dp(16), dp(9), dp(16), dp(9))
                    background = StoreTheme.roundedBox(
                        if (active) p.chipActiveBg else p.chipBg,
                        dp(20).toFloat(),
                        if (active) 0 else p.outlineStroke,
                        if (active) 0 else dp(1)
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, dp(8), 0) }
                    setOnClickListener {
                        selectedCategory = cat
                        renderCurrentScreen()
                    }
                })
            }
            chipScroll.addView(chipRow)
            body.addView(chipScroll)
        } else {
            selectedCategory = "All"
        }

        /* Auto-Fetchable Fresh Drop Hero Banner (from catalog.json) */
        val fd = catalog.freshDrop
        val featuredApp = if (fd != null && fd.appId.isNotBlank()) {
            catalog.apps.firstOrNull { it.id == fd.appId } ?: catalog.apps.firstOrNull()
        } else {
            catalog.apps.firstOrNull()
        }

        if (featuredApp != null && selectedCategory == "All") {
            val heroCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = StoreTheme.roundedBox(p.surface, dp(18).toFloat())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(14), dp(4), dp(14), dp(16)) }
                setOnClickListener { showAppDetailSheet(featuredApp) }
            }

            val startCol = try { Color.parseColor(fd?.gradientStart ?: "#1D4ED8") } catch (_: Exception) { Color.parseColor("#1D4ED8") }
            val endCol = try { Color.parseColor(fd?.gradientEnd ?: "#0EA5E9") } catch (_: Exception) { Color.parseColor("#0EA5E9") }

            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = StoreTheme.gradientCard(startCol, endCol, dp(18).toFloat())
                setPadding(dp(16), dp(16), dp(16), dp(18))
            }
            banner.addView(TextView(this).apply {
                text = fd?.badge?.takeIf { it.isNotBlank() } ?: "Fresh drop • Hikma Foundation"
                textSize = 11f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#0F172A"))
                background = StoreTheme.roundedBox(Color.parseColor("#E0F2FE"), dp(12).toFloat())
                setPadding(dp(10), dp(5), dp(10), dp(5))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
            banner.addView(TextView(this).apply {
                text = fd?.title?.takeIf { it.isNotBlank() } ?: featuredApp.name
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, dp(14), 0, dp(4))
            })
            banner.addView(TextView(this).apply {
                text = fd?.subtitle?.takeIf { it.isNotBlank() } ?: featuredApp.description
                textSize = 13f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#E0F2FE"))
            })
            heroCard.addView(banner)
            heroCard.addView(buildAppRow(featuredApp, showDivider = false, padH = 14))
            body.addView(heroCard)
        }

        /* Official Apps Section (NO Refresh button — use swipe down!) */
        body.addView(TextView(this).apply {
            text = if (selectedCategory == "All") "Hikmah Official Apps" else "$selectedCategory Apps"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(dp(16), dp(4), dp(16), dp(8))
        })

        val baseList = if (selectedCategory == "All") catalog.apps
                       else catalog.apps.filter { it.category.equals(selectedCategory, ignoreCase = true) }

        /* Priority sort: Updates available first! */
        val sortedApps = baseList.sortedBy { app ->
            if (!app.isAvailable()) 2
            else if (ApkInstaller.getInstalledMeta(this, app.packageName, app.versionCode).state == InstallState.UPDATE_AVAILABLE) 0
            else 1
        }

        if (sortedApps.isEmpty()) {
            val emptyHint = if (isRefreshingCatalog) "Loading Hikmah apps from GitHub..." else "Swipe down to refresh Hikmah Store."
            body.addView(makeEmptyMessage(emptyHint))
        } else {
            sortedApps.forEachIndexed { i, app ->
                body.addView(buildAppRow(app, showDivider = i < sortedApps.lastIndex, padH = 16))
            }
        }

        scroll.addView(body)
        return wrapWithSwipeRefresh(scroll)
    }

    /* ==================== TAB 1: SEARCH ==================== */

    private fun buildSearchTab(): View {
        val p = pal()
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.bg)
        }

        val searchPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = StoreTheme.roundedBox(p.surfaceElevated, dp(26).toFloat())
            setPadding(dp(16), dp(4), dp(12), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { setMargins(dp(14), dp(12), dp(14), dp(10)) }
        }
        searchPill.addView(MaterialIconView(this, MaterialIconType.SEARCH, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { setMargins(0, 0, dp(12), 0) }
        })

        val resultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val etSearch = EditText(this).apply {
            hint = "Search Hikmah apps"
            setHintTextColor(p.textSecondary)
            setTextColor(p.textPrimary)
            textSize = 15f
            background = null
            isSingleLine = true
            setText(searchQuery)
            setSelection(searchQuery.length)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClear = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            visibility = if (searchQuery.isNotEmpty()) View.VISIBLE else View.GONE
            setOnClickListener {
                searchQuery = ""
                etSearch.setText("")
            }
        }
        btnClear.addView(MaterialIconView(this, MaterialIconType.CLOSE, p.textSecondary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
        })

        searchPill.addView(etSearch)
        searchPill.addView(btnClear)
        wrap.addView(searchPill)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        scroll.addView(resultsBox)
        wrap.addView(scroll)

        fun populateResults(q: String) {
            resultsBox.removeAllViews()
            btnClear.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
            if (q.isBlank()) {
                val recents = loadRecentSearches()
                if (recents.isNotEmpty()) {
                    resultsBox.addView(makeSectionHeading("Recent searches"))
                    for (term in recents) {
                        val rRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(16), dp(10), dp(16), dp(10))
                            setOnClickListener {
                                searchQuery = term
                                etSearch.setText(term)
                                etSearch.setSelection(term.length)
                            }
                        }
                        rRow.addView(MaterialIconView(this, MaterialIconType.SEARCH, p.textSecondary).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { setMargins(0, 0, dp(12), 0) }
                        })
                        rRow.addView(TextView(this).apply {
                            text = term; textSize = 14f; setTextColor(p.textPrimary)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        resultsBox.addView(rRow)
                    }
                }
                if (catalog.apps.isNotEmpty()) {
                    resultsBox.addView(makeSectionHeading("Available on Hikmah Store"))
                    catalog.apps.forEachIndexed { i, app ->
                        resultsBox.addView(buildAppRow(app, showDivider = i < catalog.apps.lastIndex, padH = 16))
                    }
                }
            } else {
                val ql = q.trim().lowercase()
                val matches = catalog.apps.filter {
                    it.name.lowercase().contains(ql) ||
                    it.subtitle.lowercase().contains(ql) ||
                    it.category.lowercase().contains(ql) ||
                    it.description.lowercase().contains(ql)
                }
                if (matches.isEmpty()) {
                    resultsBox.addView(makeEmptyMessage("No Hikmah apps found for \"$q\""))
                } else {
                    matches.forEachIndexed { i, app ->
                        resultsBox.addView(buildAppRow(app, showDivider = i < matches.lastIndex, padH = 16) {
                            saveRecentSearch(q.trim())
                        })
                    }
                }
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                searchQuery = s?.toString() ?: ""
                populateResults(searchQuery)
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        populateResults(searchQuery)
        return wrap
    }

    private fun loadRecentSearches(): List<String> {
        val raw = getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_RECENT, "") ?: ""
        return raw.split("|").map { it.trim() }.filter { it.isNotEmpty() }.take(5)
    }

    private fun saveRecentSearch(term: String) {
        if (term.length < 2) return
        val cur = loadRecentSearches().filterNot { it.equals(term, ignoreCase = true) }.toMutableList()
        cur.add(0, term)
        getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_RECENT, cur.take(5).joinToString("|"))
            .apply()
    }

    /* ==================== TAB 2: UPDATES & INSTALLED APPS (WITH PULL-TO-REFRESH) ==================== */

    private fun buildUpdatesTab(): View {
        val p = pal()
        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(24))
        }

        val updatesList = mutableListOf<StoreAppItem>()
        val installedList = mutableListOf<StoreAppItem>()
        val availableList = mutableListOf<StoreAppItem>()

        for (app in catalog.apps) {
            if (!app.isAvailable()) continue
            val meta = ApkInstaller.getInstalledMeta(this, app.packageName, app.versionCode)
            when (meta.state) {
                InstallState.UPDATE_AVAILABLE -> updatesList.add(app)
                InstallState.INSTALLED -> installedList.add(app)
                InstallState.NOT_INSTALLED -> availableList.add(app)
            }
        }

        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
        }
        hdr.addView(TextView(this).apply {
            text = "Available updates (${updatesList.size})"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (updatesList.isNotEmpty()) {
            hdr.addView(TextView(this).apply {
                text = "Update all"
                textSize = 13f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.primaryBtnText)
                background = StoreTheme.roundedBox(p.primaryBtnBg, dp(20).toFloat())
                setPadding(dp(16), dp(9), dp(16), dp(9))
                setOnClickListener { startDownloadFlow(updatesList.first()) }
            })
        }
        body.addView(hdr)

        /* Store Self-Update Card */
        val self = catalog.selfUpdate
        if (self != null && self.versionCode > STORE_VERSION_CODE && self.apkUrl.isNotBlank()) {
            val selfCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = StoreTheme.roundedBox(p.surface, dp(14).toFloat(), p.accentBlue, dp(1))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(14), 0, dp(14), dp(12)) }
            }
            selfCard.addView(StoreLogoView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            })
            val txtBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            txtBox.addView(TextView(this).apply {
                text = "Hikmah Store v${self.versionName} ready"
                textSize = 14f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            })
            txtBox.addView(TextView(this).apply {
                text = "${self.sizeLabel} • Tap to update Store"
                textSize = 12f; setTextColor(p.textSecondary)
            })
            selfCard.addView(txtBox)
            selfCard.addView(makeActionPill("Update", filled = true) { startSelfUpdate(self) })
            body.addView(selfCard)
        }

        if (updatesList.isEmpty()) {
            body.addView(makeEmptyMessage("All installed Hikmah apps are up to date.\nSwipe down to check for updates."))
        } else {
            updatesList.forEachIndexed { i, app ->
                body.addView(buildAppRow(app, showDivider = i < updatesList.lastIndex, padH = 16))
            }
        }

        if (installedList.isNotEmpty()) {
            body.addView(makeSectionHeading("Installed Hikmah Apps (${installedList.size})"))
            installedList.forEachIndexed { i, app ->
                body.addView(buildAppRow(app, showDivider = i < installedList.lastIndex, padH = 16))
            }
        }

        if (availableList.isNotEmpty()) {
            body.addView(makeSectionHeading("Ready to Install (${availableList.size})"))
            availableList.forEachIndexed { i, app ->
                body.addView(buildAppRow(app, showDivider = i < availableList.lastIndex, padH = 16))
            }
        }

        scroll.addView(body)
        return wrapWithSwipeRefresh(scroll)
    }

    /* ==================== TAB 3: ABOUT (HIKMA FOUNDATION • HIKMAH OS • COBRA GOLEM TECH) ==================== */

    private fun buildAboutTab(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(28))
        }

        /* 1. App Identity Card */
        val idCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(18).toFloat())
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        idCard.addView(StoreLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        })
        val idTxt = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        idTxt.addView(TextView(this).apply {
            text = "Hikmah Store (Android)"
            textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        idTxt.addView(TextView(this).apply {
            text = "Version $STORE_BUILD_VERSION (Build $STORE_VERSION_CODE)"
            textSize = 12.5f; setTextColor(p.textSecondary)
        })
        idTxt.addView(TextView(this).apply {
            text = "Official • 100% Free • Zero Ads"
            textSize = 11f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.chipActiveText)
            background = StoreTheme.roundedBox(p.chipActiveBg, dp(10).toFloat())
            setPadding(dp(9), dp(3), dp(9), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
        })
        idCard.addView(idTxt)
        body.addView(idCard)

        fun addInfoCard(title: String, tag: String, desc: String) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = StoreTheme.roundedBox(p.surface, dp(16).toFloat())
                setPadding(dp(16), dp(15), dp(16), dp(15))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(12), 0, 0) }
            }
            card.addView(TextView(this).apply {
                text = tag.uppercase()
                textSize = 10.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.accentBlue)
            })
            card.addView(TextView(this).apply {
                text = title
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary)
                setPadding(0, dp(2), 0, dp(6))
            })
            card.addView(TextView(this).apply {
                text = desc
                textSize = 13.5f
                setTextColor(p.textSecondary)
                setLineSpacing(dp(3).toFloat(), 1f)
            })
            body.addView(card)
        }

        addInfoCard(
            title = "Hikma Foundation",
            tag = "Community & Mission",
            desc = "Hikma Foundation is dedicated to empowering youth and communities through beneficial education, ethical digital tools, and open-access software. Every app released under the Hikmah ecosystem is strictly free of intrusive ads, trackers, and harmful distractions."
        )

        addInfoCard(
            title = "Hikmah OS Ecosystem",
            tag = "Desktop & Mobile",
            desc = "Hikmah OS is a clean, lightweight, fast operating system engineered for students, educators, and everyday creators. Hikmah Store (Android) extends the Hikmah OS vision to mobile devices — delivering native, distraction-free utilities built from the ground up."
        )

        addInfoCard(
            title = "Cobra Golem Tech",
            tag = "Engineering & Development",
            desc = "Designed and developed by Mohammed Salim Ahmed (Cobra Golem Tech). All Android apps distributed on Hikmah Store are open-source and served directly from verified GitHub Releases so anyone can inspect, trust, and contribute."
        )

        /* Quick Links Card */
        val linksCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(16).toFloat())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(12), 0, 0) }
        }
        linksCard.addView(makeSettingsRow("GitHub Source Repository", "cobragolem-tech/hikmahstore-android") {
            openExternalUrl(REPO_URL)
        })
        linksCard.addView(makeDivider())
        linksCard.addView(makeSettingsRow("Cobra Golem Website", "cobragolem.in") {
            openExternalUrl(WEB_URL)
        })
        body.addView(linksCard)

        body.addView(TextView(this).apply {
            text = "Package: com.cobragolem.hikmahstore.android"
            textSize = 11.5f
            setTextColor(p.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        })

        scroll.addView(body)
        return scroll
    }

    /* ==================== DEDICATED SETTINGS SCREEN (FROM TOP-RIGHT 3 LINES) ==================== */

    private fun buildSettingsScreen(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(24))
        }

        val group = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(16).toFloat())
        }

        /* Opens dedicated Appearance screen (does NOT auto-switch on tap!) */
        group.addView(makeSettingsRow(
            "Appearance",
            if (darkMode) "Dark theme" else "Light theme"
        ) {
            pushOverlayPage(2, "Appearance", buildAppearanceScreen())
        })
        group.addView(makeDivider())

        group.addView(makeSettingsRow(
            "Storage & APK cache",
            "Cached APKs: ${ApkInstaller.getCacheSizeLabel(this)} — tap to clear"
        ) {
            ApkInstaller.clearApkCache(this)
            File(cacheDir, "icons").listFiles()?.forEach { it.delete() }
            CatalogRepository.clearScreenshotCache()
            bitmapCache.clear()
            Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show()
            rebuildOpenOverlaysForTheme()
        })
        group.addView(makeDivider())

        /* Kept in Settings as explicitly requested */
        group.addView(makeSettingsRow(
            "Refresh Store catalog",
            "Sync latest apps, icons & screenshots from GitHub"
        ) {
            refreshCatalogAsync(silent = false, showSpinner = false)
        })
        group.addView(makeDivider())

        group.addView(makeSettingsRow(
            "Check for Store updates",
            "Current version: Hikmah Store (Android) v$STORE_BUILD_VERSION"
        ) {
            val self = catalog.selfUpdate
            if (self != null && self.versionCode > STORE_VERSION_CODE && self.apkUrl.isNotBlank()) {
                startSelfUpdate(self)
            } else {
                refreshCatalogAsync(silent = false, showSpinner = false)
            }
        })

        body.addView(group)
        scroll.addView(body)
        return scroll
    }

    /* ==================== DEDICATED APPEARANCE SUB-SCREEN (ON/OFF SWITCH AT TOP) ==================== */

    private fun buildAppearanceScreen(): View {
        val p = pal()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(24))
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(16).toFloat())
            setPadding(dp(18), dp(16), dp(16), dp(16))
        }

        val txtCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        txtCol.addView(TextView(this).apply {
            text = "Dark Mode"
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        })
        txtCol.addView(TextView(this).apply {
            text = if (darkMode) "On — dark theme enabled" else "Off — light theme enabled"
            textSize = 12.5f
            setTextColor(p.textSecondary)
            setPadding(0, dp(2), 0, 0)
        })

        val themeSwitch = SwitchCompat(this).apply {
            isChecked = darkMode
            setOnCheckedChangeListener { _, isChecked ->
                setDarkTheme(isChecked)
            }
        }

        card.addView(txtCol)
        card.addView(themeSwitch)
        card.setOnClickListener { themeSwitch.toggle() }
        body.addView(card)

        return body
    }

    /* ==================== APP ROW ==================== */

    private fun buildAppRow(
        app: StoreAppItem,
        showDivider: Boolean,
        padH: Int,
        onBeforeOpen: (() -> Unit)? = null
    ): View {
        val p = pal()
        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(padH), dp(11), dp(padH), dp(11))
            setOnClickListener {
                onBeforeOpen?.invoke()
                showAppDetailSheet(app)
            }
        }

        val icon = buildAppIconView(app, 54)
        val meta = ApkInstaller.getInstalledMeta(this, app.packageName, app.versionCode)
        val dlPct = activeDownloads[app.id]

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(10), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        info.addView(TextView(this).apply {
            text = app.name
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        info.addView(TextView(this).apply {
            text = app.subtitle
            textSize = 12f
            setTextColor(p.textSecondary)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })

        val subLine = when {
            dlPct != null -> if (dlPct >= 0) "Downloading $dlPct%..." else "Downloading..."
            !app.isAvailable() -> "${app.sizeLabel}  •  Coming Soon"
            meta.state == InstallState.INSTALLED -> "✓ Installed  •  v${meta.installedVersionName}  •  ${app.sizeLabel}"
            meta.state == InstallState.UPDATE_AVAILABLE -> "↑ Update v${app.versionName} available  •  ${app.sizeLabel}"
            else -> "${app.rating} ★  •  ${app.sizeLabel}  •  Free"
        }
        info.addView(TextView(this).apply {
            text = subLine
            textSize = 11.5f
            setTextColor(
                if (meta.state == InstallState.INSTALLED || meta.state == InstallState.UPDATE_AVAILABLE || dlPct != null)
                    p.accentBlue else p.textSecondary
            )
            setPadding(0, dp(2), 0, 0)
        })

        val actionBtn: View = when {
            dlPct != null -> makeActionPill("Cancel", filled = false) {
                ApkInstaller.cancelDownload(app.id)
                activeDownloads.remove(app.id)
                renderCurrentScreen()
            }
            !app.isAvailable() -> makeActionPill("Soon", filled = false) {
                showAppDetailSheet(app)
            }
            meta.state == InstallState.INSTALLED -> makeActionPill("Open", filled = true) {
                if (!ApkInstaller.openInstalledApp(this, app.packageName)) {
                    Toast.makeText(this, "Could not launch ${app.name}", Toast.LENGTH_SHORT).show()
                }
            }
            meta.state == InstallState.UPDATE_AVAILABLE -> makeActionPill("Update", filled = true) {
                startDownloadFlow(app)
            }
            else -> makeActionPill("Install", filled = true) {
                startDownloadFlow(app)
            }
        }

        row.addView(icon)
        row.addView(info)
        row.addView(actionBtn)
        container.addView(row)
        if (showDivider) {
            container.addView(makeDivider(marginStart = dp(84)))
        }
        return container
    }

    /* ==================== FULLSCREEN SCREENSHOT VIEWER (100% FIXED!) ==================== */

    private fun downloadDownsampledBitmap(urlStr: String, targetMaxPx: Int): Bitmap? {
        bitmapCache[urlStr]?.let { return it }
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 9000
                readTimeout = 12000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "HikmahStore-Android/1.2")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return null
            }
            val bytes = conn.inputStream.use { it.readBytes() }
            conn.disconnect()

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / sample > targetMaxPx || bounds.outHeight / sample > targetMaxPx) {
                sample *= 2
            }
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (bmp != null && bitmapCache.size < 28) {
                bitmapCache[urlStr] = bmp
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun showFullScreenGallery(bitmaps: List<Bitmap>, startIndex: Int) {
        if (bitmaps.isEmpty()) return
        var curIdx = startIndex.coerceIn(0, bitmaps.lastIndex)

        val dlg = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val iv = ImageView(this).apply {
            setImageBitmap(bitmaps[curIdx])
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ).apply {
                setMargins(dp(8), dp(58), dp(8), dp(28))
            }
        }
        frame.addView(iv)

        val counterTv = TextView(this).apply {
            text = "${curIdx + 1} / ${bitmaps.size}"
            textSize = 13f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            background = StoreTheme.roundedBox(Color.argb(175, 28, 28, 30), dp(16).toFloat())
            setPadding(dp(14), dp(7), dp(14), dp(7))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply { setMargins(dp(16), dp(18), 0, 0) }
        }
        frame.addView(counterTv)

        val closeBtn = FrameLayout(this).apply {
            background = StoreTheme.roundedBox(Color.argb(175, 28, 28, 30), dp(20).toFloat())
            layoutParams = FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(14), dp(16), 0)
            }
            setOnClickListener { dlg.dismiss() }
        }
        closeBtn.addView(MaterialIconView(this, MaterialIconType.CLOSE, Color.WHITE).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        })
        frame.addView(closeBtn)

        if (bitmaps.size > 1) {
            val prevBtn = FrameLayout(this).apply {
                background = StoreTheme.roundedBox(Color.argb(165, 28, 28, 30), dp(22).toFloat())
                layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER_VERTICAL or Gravity.START).apply {
                    setMargins(dp(12), 0, 0, 0)
                }
            }
            prevBtn.addView(MaterialIconView(this, MaterialIconType.CHEVRON_LEFT, Color.WHITE).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })

            val nextBtn = FrameLayout(this).apply {
                background = StoreTheme.roundedBox(Color.argb(165, 28, 28, 30), dp(22).toFloat())
                layoutParams = FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER_VERTICAL or Gravity.END).apply {
                    setMargins(0, 0, dp(12), 0)
                }
            }
            nextBtn.addView(MaterialIconView(this, MaterialIconType.CHEVRON_RIGHT, Color.WHITE).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
            })

            fun updateSlide() {
                iv.setImageBitmap(bitmaps[curIdx])
                counterTv.text = "${curIdx + 1} / ${bitmaps.size}"
                prevBtn.alpha = if (curIdx > 0) 1f else 0.3f
                nextBtn.alpha = if (curIdx < bitmaps.lastIndex) 1f else 0.3f
            }
            prevBtn.setOnClickListener { if (curIdx > 0) { curIdx--; updateSlide() } }
            nextBtn.setOnClickListener { if (curIdx < bitmaps.lastIndex) { curIdx++; updateSlide() } }
            updateSlide()
            frame.addView(prevBtn)
            frame.addView(nextBtn)
        }

        dlg.setContentView(frame)
        dlg.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT
        )
        dlg.show()
    }

    /* ==================== APP DETAIL BOTTOM SHEET (HANDLE-ONLY SWIPE + SMOOTH SCROLL!) ==================== */

    @SuppressLint("ClickableViewAccessibility")
    private fun showAppDetailSheet(app: StoreAppItem) {
        val p = pal()
        val dialog = BottomSheetDialog(this)
        openSheetDialog = dialog
        openSheetAppId = app.id

        val sheetBgColor = if (p.dark) p.surface else Color.WHITE
        val sheetRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.topRoundedBox(sheetBgColor, dp(24).toFloat())
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        /* 1. Top Fixed Handle Strip — ONLY THIS AREA SWIPES UP/DOWN TO CLOSE! */
        val handleArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(12), dp(18), dp(6))
        }
        val handlePill = View(this).apply {
            background = StoreTheme.roundedBox(p.outlineStroke, dp(3).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(5)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        }
        handleArea.addView(handlePill)

        /* Top Action Row inside fixed header (GitHub + Close X) */
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        topRow.addView(TextView(this).apply {
            text = "GitHub"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accentBlue)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { openExternalUrl(REPO_URL) }
        })
        val btnClose = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { dialog.dismiss() }
        }
        btnClose.addView(MaterialIconView(this, MaterialIconType.CLOSE, p.textPrimary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        })
        topRow.addView(btnClose)
        handleArea.addView(topRow)

        /* Handle-only interactive swipe: drag UP -> 100% Full Screen; drag DOWN -> 85% or Dismiss! */
        val screenH = resources.displayMetrics.heightPixels
        val peekH = (screenH * 0.84f).roundToInt()
        val fullH = screenH
        var sheetContainerView: View? = null
        var isFullScreenSheet = false
        var startHeight = peekH
        var downRawY = 0f
        var draggingHandle = false

        fun animateSheetHeight(targetH: Int, full: Boolean) {
            val bs = sheetContainerView ?: return
            isFullScreenSheet = full
            sheetRoot.background = if (full) StoreTheme.topRoundedBox(sheetBgColor, 0f)
                                   else StoreTheme.topRoundedBox(sheetBgColor, dp(24).toFloat())
            val fromH = bs.layoutParams.height.takeIf { it > 0 } ?: bs.height
            android.animation.ValueAnimator.ofInt(fromH, targetH).apply {
                duration = 210L
                interpolator = DecelerateInterpolator(1.5f)
                addUpdateListener { anim ->
                    bs.layoutParams.height = anim.animatedValue as Int
                    bs.requestLayout()
                }
                start()
            }
            sheetRoot.animate().translationY(0f).setDuration(180L).start()
        }

        handleArea.setOnTouchListener { _, ev ->
            val bs = sheetContainerView
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = ev.rawY
                    startHeight = bs?.layoutParams?.height?.takeIf { it > 0 } ?: peekH
                    draggingHandle = true
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (draggingHandle && bs != null) {
                        val dy = ev.rawY - downRawY
                        if (dy < 0f) {
                            /* Swiping UP -> dynamically grow sheet right to top of screen! */
                            val nh = (startHeight - dy).roundToInt().coerceIn(peekH, fullH)
                            bs.layoutParams.height = nh
                            bs.requestLayout()
                            sheetRoot.translationY = 0f
                        } else if (isFullScreenSheet && dy < dp(120)) {
                            /* Pulling down slightly from full screen -> shrink back smoothly */
                            val nh = (fullH - dy).roundToInt().coerceIn(peekH, fullH)
                            bs.layoutParams.height = nh
                            bs.requestLayout()
                            sheetRoot.translationY = 0f
                        } else {
                            /* Pulling down further -> slide down toward dismiss */
                            sheetRoot.translationY = max(0f, dy - if (isFullScreenSheet) (fullH - peekH) else 0)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (draggingHandle) {
                        val dy = ev.rawY - downRawY
                        draggingHandle = false
                        when {
                            dy < -dp(35) -> {
                                /* Swiped UP -> expand cleanly to 100% fullscreen! */
                                animateSheetHeight(fullH, true)
                            }
                            isFullScreenSheet && dy > dp(45) && dy < dp(175) -> {
                                /* Gentle pull down from fullscreen -> snap cleanly back to 84% card */
                                animateSheetHeight(peekH, false)
                            }
                            (!isFullScreenSheet && dy > dp(85)) || (isFullScreenSheet && dy >= dp(175)) -> {
                                /* Strong pull down -> dismiss smoothly */
                                sheetRoot.animate()
                                    .translationY(screenH.toFloat())
                                    .setDuration(190L)
                                    .withEndAction { dialog.dismiss() }
                                    .start()
                            }
                            else -> {
                                animateSheetHeight(if (isFullScreenSheet) fullH else peekH, isFullScreenSheet)
                            }
                        }
                    }
                    true
                }
                else -> false
            }
        }

        sheetRoot.addView(handleArea)
        sheetRoot.addView(makeDivider())

        /* 2. Free-Scrolling Body (NEVER steals gesture to close sheet!) */
        val scroll = ScrollView(this).apply {
            isNestedScrollingEnabled = false
            isVerticalScrollBarEnabled = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(28))
        }

        /* App Header */
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        hdr.addView(buildAppIconView(app, 68))
        val hInfo = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        hInfo.addView(TextView(this).apply {
            text = app.name
            textSize = 21f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        hInfo.addView(TextView(this).apply {
            text = app.developer
            textSize = 13.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.accentBlue)
            setPadding(0, dp(2), 0, dp(2))
        })
        hInfo.addView(TextView(this).apply {
            text = "Zero ads • Open source • Halal"
            textSize = 12f; setTextColor(p.textSecondary)
        })
        hdr.addView(hInfo)
        content.addView(hdr)

        /* 3-Column Metrics */
        val metrics = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        val verLabel = if (app.versionName.firstOrNull()?.isDigit() == true) "v${app.versionName}" else app.versionName
        metrics.addView(makeMetricCol("${app.rating} ★", "Hikmah Rated"))
        metrics.addView(makeVertDivider())
        metrics.addView(makeMetricCol(verLabel, "Version"))
        metrics.addView(makeVertDivider())
        metrics.addView(makeMetricCol(app.sizeLabel, "Download size"))
        content.addView(metrics)

        /* Download progress */
        val progBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (activeDownloads.containsKey(app.id)) View.VISIBLE else View.GONE
            setPadding(0, 0, 0, dp(10))
        }
        val progLbl = TextView(this).apply {
            text = "Downloading..."
            textSize = 12f; setTextColor(p.accentBlue)
            setPadding(0, 0, 0, dp(4))
        }
        val progBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = activeDownloads[app.id] ?: 0
            progressTintList = ColorStateList.valueOf(p.accentBlue)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8))
        }
        progBox.addView(progLbl)
        progBox.addView(progBar)
        content.addView(progBox)
        openSheetProgressBar = progBar
        openSheetProgressLbl = progLbl

        /* Action Pills */
        val actionBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(16))
        }
        openSheetActionBox = actionBox
        populateSheetActions(app, actionBox, progBox, dialog)
        content.addView(actionBox)

        /* Auto-Discovered Screenshots Carousel (Hides when folder is empty) */
        val shotsSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 0, 0, dp(16))
        }
        shotsSection.addView(TextView(this).apply {
            text = "Preview"
            textSize = 15.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(0, 0, 0, dp(8))
        })
        val shotsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val shotsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        shotsScroll.addView(shotsRow)
        shotsSection.addView(shotsScroll)
        content.addView(shotsSection)

        val loadedShots = mutableListOf<Bitmap>()
        if (app.screenshotsFolder.isNotBlank()) {
            Thread {
                val urls = CatalogRepository.fetchAppScreenshots(app.screenshotsFolder)
                if (urls.isNotEmpty()) {
                    for (imgUrl in urls.take(10)) {
                        val bmp = downloadDownsampledBitmap(imgUrl, 1280) ?: continue
                        runOnUiThread {
                            if (openSheetAppId != app.id || !dialog.isShowing) return@runOnUiThread
                            val shotIdx = loadedShots.size
                            loadedShots.add(bmp)
                            shotsSection.visibility = View.VISIBLE

                            val targetH = dp(215)
                            val aspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1).toFloat()
                            val targetW = (targetH * aspect).roundToInt().coerceIn(dp(115), dp(300))

                            val iv = ImageView(this@MainActivity).apply {
                                setImageBitmap(bmp)
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                clipToOutline = true
                                outlineProvider = object : ViewOutlineProvider() {
                                    override fun getOutline(v: View, outline: Outline) {
                                        outline.setRoundRect(0, 0, v.width, v.height, dp(14).toFloat())
                                    }
                                }
                                layoutParams = LinearLayout.LayoutParams(targetW, targetH).apply {
                                    setMargins(0, 0, dp(10), 0)
                                }
                                setOnClickListener {
                                    showFullScreenGallery(loadedShots.toList(), shotIdx)
                                }
                            }
                            shotsRow.addView(iv)
                        }
                    }
                }
            }.start()
        }

        /* What's new */
        if (app.whatsNew.isNotBlank()) {
            content.addView(TextView(this).apply {
                text = "What's new •"
                textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
                setPadding(0, dp(2), 0, dp(4))
            })
            if (catalog.updatedAt.isNotBlank()) {
                content.addView(TextView(this).apply {
                    text = "Updated ${catalog.updatedAt}"
                    textSize = 12f; setTextColor(p.textSecondary)
                    setPadding(0, 0, 0, dp(6))
                })
            }
            content.addView(TextView(this).apply {
                text = app.whatsNew
                textSize = 13.5f; setTextColor(p.textPrimary)
                setLineSpacing(dp(3).toFloat(), 1f)
                setPadding(0, 0, 0, dp(16))
            })
        }

        /* About this app */
        content.addView(TextView(this).apply {
            text = "About this app"
            textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(0, dp(2), 0, dp(6))
        })
        content.addView(TextView(this).apply {
            text = app.description
            textSize = 13.5f; setTextColor(p.textSecondary)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, 0, 0, dp(14))
        })

        /* Platforms */
        content.addView(TextView(this).apply {
            text = "Available on platforms"
            textSize = 15f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(0, dp(2), 0, dp(8))
        })
        val platRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (plat in app.platforms) {
            platRow.addView(TextView(this).apply {
                text = "✓  $plat"
                textSize = 12f
                includeFontPadding = false
                setTextColor(p.chipActiveText)
                background = StoreTheme.roundedBox(p.chipActiveBg, dp(10).toFloat())
                setPadding(dp(12), dp(7), dp(12), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, 0, dp(8), 0) }
            })
        }
        content.addView(platRow)

        content.addView(TextView(this).apply {
            text = "Package: ${app.packageName}"
            textSize = 11f; setTextColor(p.textSecondary)
            setPadding(0, dp(14), 0, 0)
        })

        scroll.addView(content)
        sheetRoot.addView(scroll)
        dialog.setContentView(sheetRoot)

        dialog.setOnDismissListener {
            openSheetDialog = null
            openSheetAppId = null
            openSheetProgressBar = null
            openSheetProgressLbl = null
            openSheetActionBox = null
        }

        dialog.setOnShowListener {
            val bottomSheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            if (bottomSheet != null) {
                sheetContainerView = bottomSheet
                bottomSheet.setBackgroundColor(Color.TRANSPARENT)
                bottomSheet.layoutParams.height = peekH
                bottomSheet.requestLayout()
                val behavior = BottomSheetBehavior.from(bottomSheet)
                behavior.state = BottomSheetBehavior.STATE_EXPANDED
                behavior.skipCollapsed = true
                /* Body scroll stays 100% native; handle bar controls fullscreen expand & dismiss! */
                behavior.isDraggable = false
            }
        }
        dialog.show()
    }

    private fun populateSheetActions(
        app: StoreAppItem,
        actionBox: LinearLayout,
        progBox: LinearLayout,
        dialog: BottomSheetDialog
    ) {
        actionBox.removeAllViews()
        val p = pal()
        val meta = ApkInstaller.getInstalledMeta(this, app.packageName, app.versionCode)
        val downloading = activeDownloads.containsKey(app.id)
        progBox.visibility = if (downloading) View.VISIBLE else View.GONE

        fun makeFullPill(label: String, filled: Boolean, weight: Float, onClick: () -> Unit): TextView {
            return TextView(this).apply {
                text = label
                textSize = 14f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                setTextColor(if (filled) p.primaryBtnText else p.accentBlue)
                background = if (filled) StoreTheme.roundedBox(p.primaryBtnBg, dp(22).toFloat())
                             else StoreTheme.roundedBox(Color.TRANSPARENT, dp(22).toFloat(), p.outlineStroke, dp(1))
                layoutParams = LinearLayout.LayoutParams(0, dp(44), weight).apply {
                    setMargins(dp(4), 0, dp(4), 0)
                }
                setOnClickListener { onClick() }
            }
        }

        when {
            downloading -> {
                actionBox.addView(makeFullPill("Cancel download", filled = false, weight = 1f) {
                    ApkInstaller.cancelDownload(app.id)
                    activeDownloads.remove(app.id)
                    populateSheetActions(app, actionBox, progBox, dialog)
                    renderCurrentScreen()
                })
            }
            !app.isAvailable() -> {
                actionBox.addView(makeFullPill("Coming Soon on Hikmah Store", filled = false, weight = 1f) {
                    Toast.makeText(this, "${app.name} is in development", Toast.LENGTH_SHORT).show()
                })
            }
            meta.state == InstallState.NOT_INSTALLED -> {
                actionBox.addView(makeFullPill("Install (${app.sizeLabel})", filled = true, weight = 1f) {
                    startDownloadFlow(app)
                    populateSheetActions(app, actionBox, progBox, dialog)
                })
            }
            meta.state == InstallState.UPDATE_AVAILABLE -> {
                actionBox.addView(makeFullPill("Uninstall", filled = false, weight = 1f) {
                    ApkInstaller.uninstallApp(this, app.packageName)
                    dialog.dismiss()
                })
                actionBox.addView(makeFullPill("Update", filled = true, weight = 1f) {
                    startDownloadFlow(app)
                    populateSheetActions(app, actionBox, progBox, dialog)
                })
            }
            else -> {
                actionBox.addView(makeFullPill("Uninstall", filled = false, weight = 1f) {
                    ApkInstaller.uninstallApp(this, app.packageName)
                    dialog.dismiss()
                })
                actionBox.addView(makeFullPill("Open", filled = true, weight = 1f) {
                    ApkInstaller.openInstalledApp(this, app.packageName)
                    dialog.dismiss()
                })
            }
        }
    }

    /* ==================== APK DOWNLOAD & INSTALL ==================== */

    private fun startDownloadFlow(app: StoreAppItem) {
        if (!app.isAvailable()) return
        if (!ApkInstaller.canInstallPackages(this)) {
            showThemedDialog(
                title = "Allow App Installs",
                message = "Hikmah Store needs permission to install APKs on this phone. Tap 'Open Settings' and enable 'Allow from this source' for Hikmah Store.",
                positiveText = "Open Settings",
                onPositive = { ApkInstaller.openInstallPermissionSettings(this) },
                neutralText = "Cancel",
                onNeutral = null
            )
            return
        }

        activeDownloads[app.id] = 0
        renderCurrentScreen()

        ApkInstaller.downloadAndInstall(
            context = this,
            appId = app.id,
            apkUrl = app.apkUrl,
            onProgress = { pct, done, total ->
                activeDownloads[app.id] = pct
                if (openSheetAppId == app.id) {
                    openSheetProgressBar?.isIndeterminate = pct < 0
                    if (pct >= 0) openSheetProgressBar?.progress = pct
                    val mbDone = String.format("%.1f", done / (1024.0 * 1024.0))
                    val mbTot = if (total > 0) String.format(" / %.1f MB", total / (1024.0 * 1024.0)) else " MB"
                    openSheetProgressLbl?.text = if (pct >= 0) "Downloading $pct%  ($mbDone$mbTot)" else "Downloading $mbDone MB..."
                }
            },
            onComplete = { _ ->
                activeDownloads.remove(app.id)
                Toast.makeText(this, "Launching installer for ${app.name}...", Toast.LENGTH_SHORT).show()
                openSheetDialog?.dismiss()
                renderCurrentScreen()
            },
            onError = { msg ->
                activeDownloads.remove(app.id)
                Toast.makeText(this, "Download error: $msg", Toast.LENGTH_LONG).show()
                openSheetDialog?.dismiss()
                renderCurrentScreen()
            }
        )
    }

    private fun startSelfUpdate(self: StoreSelfUpdate) {
        if (!ApkInstaller.canInstallPackages(this)) {
            ApkInstaller.openInstallPermissionSettings(this)
            return
        }
        Toast.makeText(this, "Downloading Hikmah Store v${self.versionName}...", Toast.LENGTH_SHORT).show()
        ApkInstaller.downloadAndInstall(
            context = this,
            appId = "hikmahstore-android",
            apkUrl = self.apkUrl,
            onProgress = { _, _, _ -> },
            onComplete = { Toast.makeText(this, "Installing Hikmah Store update...", Toast.LENGTH_SHORT).show() },
            onError = { msg -> Toast.makeText(this, "Store update failed: $msg", Toast.LENGTH_LONG).show() }
        )
    }

    /* ==================== THEMED DIALOG & SMALL UI HELPERS ==================== */

    private fun showThemedDialog(
        title: String,
        message: String,
        positiveText: String,
        onPositive: (() -> Unit)? = null,
        neutralText: String? = null,
        onNeutral: (() -> Unit)? = null
    ) {
        val p = pal()
        val cardColor = if (p.dark) p.surfaceElevated else Color.WHITE
        val dlg = AlertDialog.Builder(this).create()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.roundedBox(cardColor, dp(22).toFloat(), p.divider, dp(1))
            setPadding(dp(22), dp(20), dp(22), dp(16))
        }
        card.addView(TextView(this).apply {
            text = title; textSize = 18.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(0, 0, 0, dp(10))
        })
        card.addView(TextView(this).apply {
            text = message; textSize = 13.5f; setTextColor(p.textSecondary)
            setLineSpacing(dp(3).toFloat(), 1f); setPadding(0, 0, 0, dp(18))
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        if (neutralText != null) {
            btnRow.addView(TextView(this).apply {
                text = neutralText; textSize = 13.5f; includeFontPadding = false
                setTypeface(null, Typeface.BOLD); setTextColor(p.accentBlue)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener { dlg.dismiss(); onNeutral?.invoke() }
            })
        }
        btnRow.addView(TextView(this).apply {
            text = positiveText; textSize = 13.5f; includeFontPadding = false
            setTypeface(null, Typeface.BOLD); setTextColor(p.primaryBtnText)
            background = StoreTheme.roundedBox(p.primaryBtnBg, dp(18).toFloat())
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), 0, 0, 0) }
            setOnClickListener { dlg.dismiss(); onPositive?.invoke() }
        })
        card.addView(btnRow)

        dlg.setView(card)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
    }

    private fun makeActionPill(label: String, filled: Boolean, onClick: () -> Unit): TextView {
        val p = pal()
        return TextView(this).apply {
            text = label
            textSize = 12.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(if (filled) p.primaryBtnText else p.accentBlue)
            background = if (filled) StoreTheme.roundedBox(p.primaryBtnBg, dp(18).toFloat())
                         else StoreTheme.roundedBox(Color.TRANSPARENT, dp(18).toFloat(), p.outlineStroke, dp(1))
            setPadding(dp(16), dp(8), dp(16), dp(8))
            minWidth = dp(76)
            setOnClickListener { onClick() }
        }
    }

    private fun makeSectionHeading(title: String, padH: Int = 16): TextView {
        val p = pal()
        return TextView(this).apply {
            text = title; textSize = 15.5f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            setPadding(dp(padH), dp(16), dp(padH), dp(8))
        }
    }

    private fun makeSettingsRow(title: String, subtitle: String, onClick: () -> Unit): LinearLayout {
        val p = pal()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { onClick() }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = title; textSize = 15f; setTextColor(p.textPrimary)
        })
        col.addView(TextView(this).apply {
            text = subtitle; textSize = 12f; setTextColor(p.textSecondary)
            setPadding(0, dp(2), 0, 0)
        })
        row.addView(col)
        row.addView(MaterialIconView(this, MaterialIconType.CHEVRON_RIGHT, p.textSecondary).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
        })
        return row
    }

    private fun makeMetricCol(top: String, bottom: String): LinearLayout {
        val p = pal()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(TextView(this@MainActivity).apply {
                text = top; textSize = 14f; gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            addView(TextView(this@MainActivity).apply {
                text = bottom; textSize = 11f; gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTextColor(p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL; setMargins(0, dp(2), 0, 0) }
            })
        }
    }

    private fun makeVertDivider(): View {
        return View(this).apply {
            setBackgroundColor(pal().divider)
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(26))
        }
    }

    private fun makeDivider(marginStart: Int = 0): View {
        return View(this).apply {
            setBackgroundColor(pal().divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                setMargins(marginStart, 0, 0, 0)
            }
        }
    }

    private fun makeEmptyMessage(textMsg: String): TextView {
        return TextView(this).apply {
            text = textMsg; textSize = 13.5f; setTextColor(pal().textSecondary)
            gravity = Gravity.CENTER; setPadding(dp(24), dp(32), dp(24), dp(32))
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

