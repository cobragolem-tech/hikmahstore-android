package com.cobragolem.hikmahstore

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.graphics.Outline
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private companion object {
        const val PREFS = "hikmah_store_prefs"
        const val KEY_THEME = "theme_mode" // 0=dark, 1=light
        const val KEY_RECENT = "recent_searches"
        const val REPO_URL = "https://github.com/cobragolem-tech/hikmahstore-android"
        const val STORE_BUILD_VERSION = "1.1.0"
        const val STORE_VERSION_CODE = 2
    }

    private var darkMode = true
    private var activeTab = 0 // 0=Apps, 1=Search, 2=Updates, 3=You
    private var selectedCategory = "All"
    private var searchQuery = ""
    private var catalog: StoreCatalog = CatalogRepository.parseCatalog("""{"apps":[]}""")

    private val activeDownloads = mutableMapOf<String, Int>()
    private val bitmapCache = mutableMapOf<String, Bitmap>()

    private var openSheetDialog: BottomSheetDialog? = null
    private var openSheetAppId: String? = null
    private var openSheetProgressBar: ProgressBar? = null
    private var openSheetProgressLbl: TextView? = null
    private var openSheetActionBox: LinearLayout? = null

    private lateinit var rootLayout: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var contentContainer: FrameLayout
    private lateinit var bottomNav: LinearLayout

    private fun pal(): StorePalette = if (darkMode) StoreTheme.DARK else StoreTheme.LIGHT
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        darkMode = prefs.getInt(KEY_THEME, 0) == 0
        catalog = CatalogRepository.loadCachedOrFallback(this)

        buildShell()
        renderCurrentTab()
        refreshCatalogAsync(silent = true)
    }

    override fun onResume() {
        super.onResume()
        rebuildChrome()
        renderCurrentTab()
    }

    private fun refreshCatalogAsync(silent: Boolean) {
        Thread {
            val remote = CatalogRepository.fetchRemoteCatalog(this)
            runOnUiThread {
                if (remote != null) {
                    catalog = remote
                    rebuildChrome()
                    renderCurrentTab()
                    if (!silent) Toast.makeText(this, "Catalog synced from GitHub", Toast.LENGTH_SHORT).show()
                } else if (!silent) {
                    Toast.makeText(this, "Using offline catalog", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /* ==================== MAIN SHELL (MODERN MATERIAL 3 CHROME) ==================== */

    private fun buildShell() {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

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

        rootLayout.addView(topBar)
        rootLayout.addView(contentContainer)
        rootLayout.addView(bottomNav)
        setContentView(rootLayout)

        rebuildChrome()
    }

    private fun applySystemBars() {
        val p = pal()
        window.statusBarColor = p.bg
        window.navigationBarColor = p.navBg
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
        onClick: () -> Unit
    ): FrameLayout {
        val p = pal()
        val wrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                setMargins(0, 0, dp(8), 0)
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

        /* 1. Modern Material 3 Top Bar */
        topBar.removeAllViews()
        val storeIcon = AppBadgeIconView(this, "store", "#1E88E5").apply {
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
        val btnUpd = makeCircleIconButton(MaterialIconType.DOWNLOAD_TRAY, pendingUp) {
            switchTab(2)
        }
        val btnTheme = makeCircleIconButton(
            if (darkMode) MaterialIconType.THEME_SUN else MaterialIconType.THEME_MOON
        ) {
            toggleTheme()
        }

        val avatar = TextView(this).apply {
            text = "CG"
            textSize = 12f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = StoreTheme.roundedBox(Color.parseColor("#1E88E5"), dp(18).toFloat(), p.accentBlue, dp(2))
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            setOnClickListener { showProfileSheet() }
        }

        topBar.addView(storeIcon)
        topBar.addView(storeTitle)
        topBar.addView(btnUpd)
        topBar.addView(btnTheme)
        topBar.addView(avatar)

        /* 2. Pixel-Aligned Material 3 Bottom Navigation Bar */
        bottomNav.removeAllViews()
        val tabs = listOf(
            Triple(MaterialIconType.APPS, "Apps", 0),
            Triple(MaterialIconType.SEARCH, "Search", 1),
            Triple(MaterialIconType.UPDATES, "Updates", 2),
            Triple(MaterialIconType.YOU, "You", 3)
        )
        for ((iconType, label, idx) in tabs) {
            val active = (idx == activeTab)
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { switchTab(idx) }
            }

            /* Pill container with perfectly centered Material vector icon */
            val pill = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(60), dp(30)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
                background = if (active) StoreTheme.roundedBox(p.navActivePill, dp(15).toFloat()) else null
            }
            val iconView = MaterialIconView(
                this,
                iconType,
                if (active) p.navActiveIcon else p.navIdleIcon,
                filled = active
            ).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
            }
            pill.addView(iconView)

            /* Red/blue update dot on Updates tab if update pending */
            if (idx == 2 && pendingUp > 0 && !active) {
                val dot = View(this).apply {
                    background = StoreTheme.roundedBox(p.accentBlue, dp(4).toFloat())
                    layoutParams = FrameLayout.LayoutParams(dp(7), dp(7), Gravity.TOP or Gravity.END).apply {
                        setMargins(0, dp(3), dp(14), 0)
                    }
                }
                pill.addView(dot)
            }

            /* Strictly centered label with zero font-padding drift */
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
        rebuildChrome()
        renderCurrentTab()
    }

    private fun toggleTheme() {
        darkMode = !darkMode
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_THEME, if (darkMode) 0 else 1).apply()
        rebuildChrome()
        renderCurrentTab()
    }

    private fun renderCurrentTab() {
        topBar.visibility = if (activeTab == 1) View.GONE else View.VISIBLE
        contentContainer.removeAllViews()
        when (activeTab) {
            0 -> contentContainer.addView(buildAppsHomeTab())
            1 -> contentContainer.addView(buildSearchTab())
            2 -> contentContainer.addView(buildUpdatesTab())
            3 -> contentContainer.addView(buildYouTab())
        }
    }

    /* ==================== TAB 0: APPS HOME (DYNAMIC FRESH DROP + UPDATES-FIRST SORT) ==================== */

    private fun buildAppsHomeTab(): View {
        val p = pal()
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(24))
        }

        /* 1. Horizontal Category Filter Chips */
        val chipScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(4), dp(14), dp(10))
        }
        val categories = listOf("All", "Creative", "Deen", "Ecosystem", "Utilities")
        for (cat in categories) {
            val active = (cat == selectedCategory)
            val chip = TextView(this).apply {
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
                    renderCurrentTab()
                }
            }
            chipRow.addView(chip)
        }
        chipScroll.addView(chipRow)
        body.addView(chipScroll)

        /* 2. Auto-Fetchable Fresh Drop Hero Banner (100% driven by catalog.json!) */
        val fd = catalog.freshDrop
        val featuredApp = if (fd != null && fd.appId.isNotBlank()) {
            catalog.apps.firstOrNull { it.id == fd.appId } ?: catalog.apps.firstOrNull { it.isAvailable() }
        } else {
            catalog.apps.firstOrNull { it.isAvailable() }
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

            val startCol = try {
                Color.parseColor(fd?.gradientStart ?: "#1D4ED8")
            } catch (_: Exception) { Color.parseColor("#1D4ED8") }
            val endCol = try {
                Color.parseColor(fd?.gradientEnd ?: "#0EA5E9")
            } catch (_: Exception) { Color.parseColor("#0EA5E9") }

            val banner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = StoreTheme.gradientCard(startCol, endCol, dp(18).toFloat())
                setPadding(dp(16), dp(16), dp(16), dp(18))
            }
            val badge = TextView(this).apply {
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
            }
            val hTitle = TextView(this).apply {
                text = fd?.title?.takeIf { it.isNotBlank() } ?: featuredApp.name
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.WHITE)
                setPadding(0, dp(14), 0, dp(4))
            }
            val hSub = TextView(this).apply {
                text = fd?.subtitle?.takeIf { it.isNotBlank() } ?: featuredApp.description
                textSize = 13f
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(Color.parseColor("#E0F2FE"))
            }
            banner.addView(badge)
            banner.addView(hTitle)
            banner.addView(hSub)
            heroCard.addView(banner)

            heroCard.addView(buildAppRow(featuredApp, showDivider = false, padH = 14))
            body.addView(heroCard)
        }

        /* 3. Section Header + Priority-Sorted Official Apps (UPDATES FIRST!) */
        val secHdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(8))
        }
        val secTitle = TextView(this).apply {
            text = if (selectedCategory == "All") "Hikmah Official Apps" else "$selectedCategory Apps"
            textSize = 17f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val refBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(4), dp(4))
            setOnClickListener { refreshCatalogAsync(silent = false) }
        }
        refBtn.addView(MaterialIconView(this, MaterialIconType.REFRESH, p.accentBlue).apply {
            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { setMargins(0, 0, dp(5), 0) }
        })
        refBtn.addView(TextView(this).apply {
            text = "Refresh"
            textSize = 12f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accentBlue)
        })
        secHdr.addView(secTitle)
        secHdr.addView(refBtn)
        body.addView(secHdr)

        val baseList = if (selectedCategory == "All") catalog.apps
                       else catalog.apps.filter { it.category.equals(selectedCategory, ignoreCase = true) }

        /* Priority Sort: 0 = Update Available -> 1 = Available/Installed -> 2 = Coming Soon */
        val sortedApps = baseList.sortedBy { app ->
            if (!app.isAvailable()) {
                2
            } else {
                val st = ApkInstaller.getInstalledMeta(this, app.packageName, app.versionCode).state
                if (st == InstallState.UPDATE_AVAILABLE) 0 else 1
            }
        }

        if (sortedApps.isEmpty()) {
            body.addView(makeEmptyMessage("No apps in $selectedCategory yet."))
        } else {
            sortedApps.forEachIndexed { i, app ->
                body.addView(buildAppRow(app, showDivider = i < sortedApps.lastIndex, padH = 16))
            }
        }

        /* 4. Trust Banner */
        val trustBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(14).toFloat())
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(14), dp(16), dp(14), dp(8)) }
        }
        trustBox.addView(TextView(this).apply {
            text = "100% Free • Zero Ads • Open Source"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accentBlue)
        })
        trustBox.addView(TextView(this).apply {
            text = "Official Android apps by Hikma Foundation & Cobra Golem Tech — installed directly from verified GitHub releases."
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(0, dp(4), 0, 0)
        })
        body.addView(trustBox)

        scroll.addView(body)
        return scroll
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
            hint = "Search Hikmah apps & tools"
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
                resultsBox.addView(makeSectionHeading("Browse Categories"))
                val quickCats = listOf("Paint", "Deen", "Creative", "Ecosystem", "Utilities")
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(14), dp(4), dp(14), dp(10))
                }
                val hs = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
                for (qc in quickCats) {
                    val pill = TextView(this).apply {
                        text = qc
                        textSize = 13f
                        includeFontPadding = false
                        setTextColor(p.textPrimary)
                        setPadding(dp(16), dp(9), dp(16), dp(9))
                        background = StoreTheme.roundedBox(p.surface, dp(18).toFloat(), p.outlineStroke, dp(1))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { setMargins(0, 0, dp(8), 0) }
                        setOnClickListener {
                            searchQuery = qc
                            etSearch.setText(qc)
                            etSearch.setSelection(qc.length)
                        }
                    }
                    row.addView(pill)
                }
                hs.addView(row)
                resultsBox.addView(hs)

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
                            text = term
                            textSize = 14f
                            setTextColor(p.textPrimary)
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        resultsBox.addView(rRow)
                    }
                }
                resultsBox.addView(makeSectionHeading("All Hikmah Apps"))
                for (app in catalog.apps) {
                    resultsBox.addView(buildAppRow(app, showDivider = true, padH = 16))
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
                    for (app in matches) {
                        resultsBox.addView(buildAppRow(app, showDivider = true, padH = 16) {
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

    /* ==================== TAB 2: DOWNLOADS & UPDATES ==================== */

    private fun buildUpdatesTab(): View {
        val p = pal()
        val scroll = ScrollView(this)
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
        val btnUpAll = TextView(this).apply {
            text = if (updatesList.isNotEmpty()) "Update all" else "Check updates"
            textSize = 13f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.primaryBtnText)
            background = StoreTheme.roundedBox(p.primaryBtnBg, dp(20).toFloat())
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener {
                if (updatesList.isNotEmpty()) {
                    startDownloadFlow(updatesList.first())
                } else {
                    refreshCatalogAsync(silent = false)
                }
            }
        }
        hdr.addView(btnUpAll)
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
            selfCard.addView(AppBadgeIconView(this, "store", "#1E88E5").apply {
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
            selfCard.addView(makeActionPill("Update", filled = true) {
                startSelfUpdate(self)
            })
            body.addView(selfCard)
        }

        if (updatesList.isEmpty()) {
            body.addView(makeEmptyMessage("All installed Hikmah apps are up to date."))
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
        return scroll
    }

    /* ==================== TAB 3: YOU (CLEAN SETTINGS + ABOUT — MERCH REMOVED FOR NOW) ==================== */

    private fun buildYouTab(): View {
        val p = pal()
        val scroll = ScrollView(this)
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(28))
        }

        val idCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(18).toFloat())
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        idCard.addView(AppBadgeIconView(this, "store", "#1E88E5").apply {
            layoutParams = LinearLayout.LayoutParams(dp(52), dp(52))
        })
        val idTxt = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        idTxt.addView(TextView(this).apply {
            text = "Hikmah Store (Android)"
            textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
        })
        idTxt.addView(TextView(this).apply {
            text = "Hikma Foundation • Cobra Golem Tech"
            textSize = 12f; setTextColor(p.textSecondary)
        })
        val badgeOff = TextView(this).apply {
            text = "Official • v$STORE_BUILD_VERSION"
            textSize = 11f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.chipActiveText)
            background = StoreTheme.roundedBox(p.chipActiveBg, dp(10).toFloat())
            setPadding(dp(8), dp(3), dp(8), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), 0, 0) }
        }
        idTxt.addView(badgeOff)
        idCard.addView(idTxt)
        body.addView(idCard)

        body.addView(makeSectionHeading("Settings", padH = 2))
        val setGroup = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.roundedBox(p.surface, dp(16).toFloat())
        }
        setGroup.addView(makeSettingsRow(
            "Appearance & Theme",
            if (darkMode) "Dark Mode active — tap to switch to Light Mode" else "Light Mode active — tap to switch to Dark Mode"
        ) { toggleTheme() })
        setGroup.addView(makeDivider())
        setGroup.addView(makeSettingsRow(
            "Manage apps & updates",
            "View installed Hikmah apps & pending updates"
        ) { switchTab(2) })
        setGroup.addView(makeDivider())
        setGroup.addView(makeSettingsRow(
            "Storage & APK cache",
            "Cached APKs: ${ApkInstaller.getCacheSizeLabel(this)} — tap to clear"
        ) {
            ApkInstaller.clearApkCache(this)
            CatalogRepository.clearScreenshotCache()
            bitmapCache.clear()
            Toast.makeText(this, "Cache cleared", Toast.LENGTH_SHORT).show()
            renderCurrentTab()
        })
        setGroup.addView(makeDivider())
        setGroup.addView(makeSettingsRow(
            "Refresh Store catalog",
            "Sync latest apps & screenshots from GitHub (${catalog.updatedAt})"
        ) { refreshCatalogAsync(silent = false) })
        setGroup.addView(makeDivider())
        setGroup.addView(makeSettingsRow(
            "About",
            "Hikmah Store (Android) • v$STORE_BUILD_VERSION • Open Source"
        ) { showAboutDialog() })

        body.addView(setGroup)
        scroll.addView(body)
        return scroll
    }

    /* ==================== APP ROW & PLAY STORE DETAIL SHEET + AUTO SCREENSHOTS ==================== */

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

        val icon = AppBadgeIconView(this, app.iconType, app.accentHex).apply {
            layoutParams = LinearLayout.LayoutParams(dp(54), dp(54))
        }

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
                renderCurrentTab()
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

    private fun downloadDownsampledBitmap(urlStr: String, targetMaxPx: Int): Bitmap? {
        bitmapCache[urlStr]?.let { return it }
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 9000
                readTimeout = 12000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "HikmahStore-Android/1.1")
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
            if (bmp != null && bitmapCache.size < 24) {
                bitmapCache[urlStr] = bmp
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }

    private fun showFullScreenScreenshot(bmp: Bitmap) {
        val dlg = AlertDialog.Builder(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen).create()
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            setOnClickListener { dlg.dismiss() }
        }
        val iv = ImageView(this).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            setOnClickListener { dlg.dismiss() }
        }
        val closeBtn = FrameLayout(this).apply {
            background = StoreTheme.roundedBox(Color.argb(160, 30, 30, 30), dp(20).toFloat())
            layoutParams = FrameLayout.LayoutParams(dp(40), dp(40), Gravity.TOP or Gravity.END).apply {
                setMargins(0, dp(36), dp(16), 0)
            }
            setOnClickListener { dlg.dismiss() }
        }
        closeBtn.addView(MaterialIconView(this, MaterialIconType.CLOSE, Color.WHITE).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        })
        frame.addView(iv)
        frame.addView(closeBtn)
        dlg.setView(frame)
        dlg.show()
    }

    private fun showAppDetailSheet(app: StoreAppItem) {
        val p = pal()
        val dialog = BottomSheetDialog(this)
        openSheetDialog = dialog
        openSheetAppId = app.id

        val sheetBgColor = if (p.dark) p.surface else Color.WHITE
        val sheetRoot = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.topRoundedBox(sheetBgColor, dp(24).toFloat())
            setPadding(dp(18), dp(10), dp(18), dp(28))
        }

        val handle = View(this).apply {
            background = StoreTheme.roundedBox(p.outlineStroke, dp(3).toFloat())
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(0, 0, 0, dp(10))
            }
        }
        sheetRoot.addView(handle)

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        val btnSrc = TextView(this).apply {
            text = "GitHub"
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.accentBlue)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { openExternalUrl(REPO_URL) }
        }
        val btnClose = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { dialog.dismiss() }
        }
        btnClose.addView(MaterialIconView(this, MaterialIconType.CLOSE, p.textPrimary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        })
        topRow.addView(btnSrc)
        topRow.addView(btnClose)
        sheetRoot.addView(topRow)

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        /* App Header */
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(16))
        }
        hdr.addView(AppBadgeIconView(this, app.iconType, app.accentHex).apply {
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(68))
        })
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

        /*
         * AUTO-DISCOVERED GITHUB SCREENSHOTS CAROUSEL:
         * Hidden (View.GONE) by default! Only appears if screenshots/<folder>/ has real images.
         */
        val shotsSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(0, 0, 0, dp(16))
        }
        shotsSection.addView(TextView(this).apply {
            text = "Preview"
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(0, 0, 0, dp(8))
        })
        val shotsScroll = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val shotsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        shotsScroll.addView(shotsRow)
        shotsSection.addView(shotsScroll)
        content.addView(shotsSection)

        /* Background fetch screenshots from GitHub folder */
        if (app.screenshotsFolder.isNotBlank()) {
            Thread {
                val urls = CatalogRepository.fetchAppScreenshots(app.screenshotsFolder)
                if (urls.isNotEmpty()) {
                    for (imgUrl in urls.take(10)) {
                        val bmp = downloadDownsampledBitmap(imgUrl, 900) ?: continue
                        runOnUiThread {
                            if (openSheetAppId != app.id || !dialog.isShowing) return@runOnUiThread
                            shotsSection.visibility = View.VISIBLE
                            val targetH = dp(210)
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
                                setOnClickListener { showFullScreenScreenshot(bmp) }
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
            content.addView(TextView(this).apply {
                text = "Updated ${catalog.updatedAt}"
                textSize = 12f; setTextColor(p.textSecondary)
                setPadding(0, 0, 0, dp(6))
            })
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
                bottomSheet.setBackgroundColor(Color.TRANSPARENT)
                BottomSheetBehavior.from(bottomSheet).state = BottomSheetBehavior.STATE_EXPANDED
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
                    renderCurrentTab()
                })
            }
            !app.isAvailable() -> {
                actionBox.addView(makeFullPill("Coming Soon on Hikmah Store", filled = false, weight = 1f) {
                    Toast.makeText(this, "${app.name} is in development by Hikma Foundation", Toast.LENGTH_SHORT).show()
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
        renderCurrentTab()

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
                renderCurrentTab()
            },
            onError = { msg ->
                activeDownloads.remove(app.id)
                Toast.makeText(this, "Download error: $msg", Toast.LENGTH_LONG).show()
                openSheetDialog?.dismiss()
                renderCurrentTab()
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

    /* ==================== PROFILE SHEET & ABOUT ==================== */

    private fun showProfileSheet() {
        val p = pal()
        val dlg = BottomSheetDialog(this)
        val sheetBgColor = if (p.dark) p.surface else Color.WHITE
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = StoreTheme.topRoundedBox(sheetBgColor, dp(24).toFloat())
            setPadding(dp(18), dp(14), dp(18), dp(26))
        }
        val hdr = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(12))
        }
        hdr.addView(TextView(this).apply {
            text = "Hikmah Store (Android)"
            textSize = 17f; setTypeface(null, Typeface.BOLD); setTextColor(p.textPrimary)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val closeWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener { dlg.dismiss() }
        }
        closeWrap.addView(MaterialIconView(this, MaterialIconType.CLOSE, p.textPrimary).apply {
            layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
        })
        hdr.addView(closeWrap)
        box.addView(hdr)

        box.addView(makeSettingsRow("Manage apps & updates", "View installed apps & updates") {
            dlg.dismiss(); switchTab(2)
        })
        box.addView(makeDivider())
        box.addView(makeSettingsRow("Switch Theme", if (darkMode) "Change to Light Mode" else "Change to Dark Mode") {
            dlg.dismiss(); toggleTheme()
        })
        box.addView(makeDivider())
        box.addView(makeSettingsRow("Refresh Catalog", "Fetch latest apps & screenshots from GitHub") {
            dlg.dismiss(); refreshCatalogAsync(silent = false)
        })
        box.addView(makeDivider())
        box.addView(makeSettingsRow("About Hikmah Store (Android)", "v$STORE_BUILD_VERSION • Cobra Golem Tech") {
            dlg.dismiss(); showAboutDialog()
        })

        dlg.setContentView(box)
        dlg.setOnShowListener {
            dlg.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
                ?.setBackgroundColor(Color.TRANSPARENT)
        }
        dlg.show()
    }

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
            text = title
            textSize = 18.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(0, 0, 0, dp(10))
        })
        card.addView(TextView(this).apply {
            text = message
            textSize = 13.5f
            setTextColor(p.textSecondary)
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, 0, 0, dp(18))
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        if (neutralText != null) {
            btnRow.addView(TextView(this).apply {
                text = neutralText
                textSize = 13.5f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.accentBlue)
                setPadding(dp(14), dp(9), dp(14), dp(9))
                setOnClickListener {
                    dlg.dismiss()
                    onNeutral?.invoke()
                }
            })
        }
        btnRow.addView(TextView(this).apply {
            text = positiveText
            textSize = 13.5f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.primaryBtnText)
            background = StoreTheme.roundedBox(p.primaryBtnBg, dp(18).toFloat())
            setPadding(dp(18), dp(9), dp(18), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(8), 0, 0, 0) }
            setOnClickListener {
                dlg.dismiss()
                onPositive?.invoke()
            }
        })
        card.addView(btnRow)

        dlg.setView(card)
        dlg.window?.setBackgroundDrawableResource(android.R.color.transparent)
        dlg.show()
    }

    private fun showAboutDialog() {
        val msg = """
            Version: $STORE_BUILD_VERSION (Build $STORE_VERSION_CODE)
            Package: com.cobragolem.hikmahstore.android

            Official Android App Store for Hikma Foundation & Hikmah OS ecosystem.
            100% Free, Zero Ads, Open Source APKs served directly from GitHub Releases.

            Developer: Mohammed Salim Ahmed
            Brand: Cobra Golem Tech • Hikma Foundation
        """.trimIndent()

        showThemedDialog(
            title = "Hikmah Store (Android)",
            message = msg,
            positiveText = "OK",
            onPositive = null,
            neutralText = "GitHub Repo",
            onNeutral = { openExternalUrl(REPO_URL) }
        )
    }

    /* ==================== SMALL UI HELPERS ==================== */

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
            text = title
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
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
                text = top
                textSize = 14f
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { gravity = Gravity.CENTER_HORIZONTAL }
            })
            addView(TextView(this@MainActivity).apply {
                text = bottom
                textSize = 11f
                gravity = Gravity.CENTER
                textAlignment = View.TEXT_ALIGNMENT_CENTER
                setTextColor(p.textSecondary)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    setMargins(0, dp(2), 0, 0)
                }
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
            text = textMsg
            textSize = 13.5f
            setTextColor(pal().textSecondary)
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(28), dp(24), dp(28))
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

