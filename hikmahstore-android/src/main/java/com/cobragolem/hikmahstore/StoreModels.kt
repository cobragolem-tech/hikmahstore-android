package com.cobragolem.hikmahstore

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class StoreSelfUpdate(
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val sizeLabel: String,
    val apkUrl: String,
    val changelog: String
)

data class FreshDropBanner(
    val appId: String,
    val badge: String,
    val title: String,
    val subtitle: String,
    val gradientStart: String,
    val gradientEnd: String
)

data class StoreAppItem(
    val id: String,
    val name: String,
    val subtitle: String,
    val category: String,
    val developer: String,
    val packageName: String,
    val versionName: String,
    val versionCode: Int,
    val sizeLabel: String,
    val rating: String,
    val tag: String,
    val accentHex: String,
    val iconType: String,
    val status: String,
    val screenshotsFolder: String,
    val apkUrl: String,
    val whatsNew: String,
    val description: String,
    val platforms: List<String>
) {
    fun isAvailable(): Boolean = status == "available" && apkUrl.isNotBlank()
}

data class StoreCatalog(
    val storeName: String,
    val updatedAt: String,
    val selfUpdate: StoreSelfUpdate?,
    val freshDrop: FreshDropBanner?,
    val apps: List<StoreAppItem>
)

object CatalogRepository {
    private const val REPO_OWNER = "cobragolem-tech"
    private const val REPO_NAME = "hikmahstore-android"
    const val CATALOG_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/catalog.json"
    private const val SCREENSHOTS_INDEX_URL =
        "https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/screenshots/index.json"

    private const val PREFS_NAME = "hikmah_store_prefs"
    private const val KEY_CACHED_JSON = "cached_catalog_json"

    /* In-memory session cache for discovered screenshot URLs per folder */
    private val screenshotCache = mutableMapOf<String, List<String>>()

    private val FALLBACK_JSON = """
    {
      "storeName": "Hikmah Store (Android)",
      "updatedAt": "2026-12-25",
      "storeSelfUpdate": {
        "packageName": "com.cobragolem.hikmahstore.android",
        "versionName": "1.1.0",
        "versionCode": 2,
        "sizeLabel": "4.2 MB",
        "apkUrl": "https://github.com/cobragolem-tech/hikmahstore-android/releases/latest/download/hikmahstore-android.apk",
        "changelog": "Hikmah Store (Android) v1.1.0"
      },
      "freshDrop": {
        "appId": "hikmah-paint",
        "badge": "Fresh drop • Hikma Foundation",
        "title": "Paint for Android: Draw & Edit Anywhere",
        "subtitle": "Windows 11 Fluent Paint with 9 brushes, 23 shapes, layers & Gallery 'Open with Paint'.",
        "gradientStart": "#1D4ED8",
        "gradientEnd": "#0EA5E9"
      },
      "apps": [
        {
          "id": "hikmah-paint",
          "name": "Paint",
          "subtitle": "Creative • Drawing • Layers",
          "category": "Creative",
          "developer": "Hikma Foundation • Cobra Golem Tech",
          "packageName": "com.cobragolem.hikmahpaint",
          "versionName": "1.0.0",
          "versionCode": 1,
          "sizeLabel": "3.8 MB",
          "rating": "4.9",
          "tag": "Featured",
          "accentHex": "#2B9BF0",
          "iconType": "paint",
          "status": "available",
          "screenshotsFolder": "hikmah-paint",
          "apkUrl": "https://github.com/cobragolem-tech/hikmahstore-android/releases/latest/download/hikmah-paint.apk",
          "whatsNew": "• Native Windows 11 style Paint for Android\n• Open any photo directly from Gallery / Files / WhatsApp\n• 9 artistic brushes, 23 shapes, layers & transparent PNG export",
          "description": "Fast, zero-ad native Android Paint built by Cobra Golem Tech for the Hikmah ecosystem. Open images directly from Gallery or File Manager using 'Open with Paint', draw smoothly with 9 artistic brushes, 23 vector shapes, layers, and save PNGs straight to Pictures/HikmahPaint.",
          "platforms": ["Android", "Hikmah OS (Linux)"]
        },
        {
          "id": "hikmah-waqt",
          "name": "Hikmah Waqt",
          "subtitle": "Deen • Hanafi Namaz • Qibla • Tasbih",
          "category": "Deen",
          "developer": "Hikma Foundation",
          "packageName": "com.cobragolem.hikmahwaqt",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~2.5 MB",
          "rating": "5.0",
          "tag": "Upcoming",
          "accentHex": "#22B14C",
          "iconType": "waqt",
          "status": "coming_soon",
          "screenshotsFolder": "hikmah-waqt",
          "apkUrl": "",
          "whatsNew": "• Launching soon exclusively on Hikmah Store",
          "description": "100% ad-free, offline Sunni Hanafi (Misl-e-Sani) Namaz timings, Qibla compass, Digital Tasbih, Masnoon Duas and Sehri/Iftar alerts.",
          "platforms": ["Android"]
        },
        {
          "id": "hikmah-connect",
          "name": "Hikmah Connect",
          "subtitle": "Ecosystem • PC ↔ Phone Wi-Fi Bridge",
          "category": "Ecosystem",
          "developer": "Cobra Golem Tech",
          "packageName": "com.cobragolem.hikmahconnect",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~3.0 MB",
          "rating": "4.9",
          "tag": "Upcoming",
          "accentHex": "#00A2E8",
          "iconType": "connect",
          "status": "coming_soon",
          "screenshotsFolder": "hikmah-connect",
          "apkUrl": "",
          "whatsNew": "• Launching soon for Hikmah OS 2.0 + Android",
          "description": "Connect your Android phone seamlessly to Hikmah OS desktop over local Wi-Fi — instant file transfer, shared clipboard sync, and phone notifications.",
          "platforms": ["Android", "Hikmah OS (Linux)"]
        },
        {
          "id": "hikmah-scan",
          "name": "Hikmah Scan",
          "subtitle": "Utilities • Offline PDF & Doc Scanner",
          "category": "Utilities",
          "developer": "Cobra Golem Tech",
          "packageName": "com.cobragolem.hikmahscan",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~4.0 MB",
          "rating": "4.8",
          "tag": "Upcoming",
          "accentHex": "#FF7F27",
          "iconType": "scan",
          "status": "coming_soon",
          "screenshotsFolder": "hikmah-scan",
          "apkUrl": "",
          "whatsNew": "• Zero-watermark student & teacher document scanner",
          "description": "Scan notes, books, and documents to crisp PDF completely offline with auto-crop and clean B&W filter — zero watermarks, zero subscriptions.",
          "platforms": ["Android"]
        },
        {
          "id": "hikma-hub",
          "name": "Hikma Hub",
          "subtitle": "Foundation • Live Programs • Namaz • Updates",
          "category": "Deen",
          "developer": "Hikma Foundation",
          "packageName": "com.cobragolem.hikmahub",
          "versionName": "Coming Soon",
          "versionCode": 0,
          "sizeLabel": "~3.2 MB",
          "rating": "5.0",
          "tag": "Upcoming",
          "accentHex": "#8E54E9",
          "iconType": "hub",
          "status": "coming_soon",
          "screenshotsFolder": "hikma-hub",
          "apkUrl": "",
          "whatsNew": "• Daily Foundation updates, live programs, Hanafi Namaz timings & study notes",
          "description": "Official Hikma Foundation community app for live programs, daily updates, Hanafi Namaz timings, youth seminars, and downloadable resources.",
          "platforms": ["Android"]
        }
      ]
    }
    """.trimIndent()

    private fun httpGetString(urlStr: String, timeoutMs: Int = 7000): String? {
        return try {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = timeoutMs
                readTimeout = timeoutMs
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "HikmahStore-Android/1.1")
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode in 200..299) {
                val raw = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                conn.disconnect()
                raw
            } else {
                conn.disconnect()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun isImageFile(name: String): Boolean {
        val low = name.lowercase()
        return low.endsWith(".png") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".webp")
    }

    fun clearScreenshotCache() {
        screenshotCache.clear()
    }

    /*
     * Automatically discovers ANY image filenames inside `screenshots/<folder>/` on GitHub!
     * 1. Checks fast rate-limit-free `screenshots/index.json` (auto-updated by GitHub Actions on push)
     * 2. Falls back to GitHub Contents API `api.github.com/repos/.../contents/screenshots/<folder>`
     *    so newly uploaded screenshots show up immediately even before Actions runs!
     * Returns emptyList() if folder has no images — UI hides the screenshots section cleanly.
     */
    fun fetchAppScreenshots(folderName: String): List<String> {
        if (folderName.isBlank()) return emptyList()
        screenshotCache[folderName]?.let { return it }

        val urls = ArrayList<String>()

        /* Primary: zero-rate-limit raw index.json */
        val indexRaw = httpGetString(SCREENSHOTS_INDEX_URL)
        if (!indexRaw.isNullOrBlank()) {
            try {
                val root = JSONObject(indexRaw)
                val arr = root.optJSONArray(folderName)
                if (arr != null) {
                    for (i in 0 until arr.length()) {
                        val file = arr.optString(i, "")
                        if (isImageFile(file)) {
                            val enc = URLEncoder.encode(file, "UTF-8").replace("+", "%20")
                            urls.add("https://raw.githubusercontent.com/$REPO_OWNER/$REPO_NAME/main/screenshots/$folderName/$enc")
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        /* Fallback: live GitHub Contents API (discovers ANY filename instantly) */
        if (urls.isEmpty()) {
            val apiUrl = "https://api.github.com/repos/$REPO_OWNER/$REPO_NAME/contents/screenshots/$folderName?ref=main"
            val apiRaw = httpGetString(apiUrl)
            if (!apiRaw.isNullOrBlank()) {
                try {
                    val arr = JSONArray(apiRaw)
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val type = obj.optString("type", "")
                        val name = obj.optString("name", "")
                        val dl = obj.optString("download_url", "")
                        if (type == "file" && isImageFile(name) && dl.isNotBlank()) {
                            urls.add(dl)
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        screenshotCache[folderName] = urls
        return urls
    }

    fun loadCachedOrFallback(context: Context): StoreCatalog {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val cached = prefs.getString(KEY_CACHED_JSON, null)
        if (!cached.isNullOrBlank()) {
            try {
                return parseCatalog(cached)
            } catch (_: Exception) {}
        }
        return parseCatalog(FALLBACK_JSON)
    }

    fun fetchRemoteCatalog(context: Context): StoreCatalog? {
        val raw = httpGetString(CATALOG_URL, 8000) ?: return null
        return try {
            val parsed = parseCatalog(raw)
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_CACHED_JSON, raw)
                .apply()
            clearScreenshotCache()
            parsed
        } catch (_: Exception) {
            null
        }
    }

    fun parseCatalog(jsonStr: String): StoreCatalog {
        val root = JSONObject(jsonStr)
        val storeName = root.optString("storeName", "Hikmah Store (Android)")
        val updatedAt = root.optString("updatedAt", "2026-12-25")

        val selfObj = root.optJSONObject("storeSelfUpdate")
        val selfUpdate = if (selfObj != null) {
            StoreSelfUpdate(
                packageName = selfObj.optString("packageName", "com.cobragolem.hikmahstore.android"),
                versionName = selfObj.optString("versionName", "1.1.0"),
                versionCode = selfObj.optInt("versionCode", 2),
                sizeLabel = selfObj.optString("sizeLabel", "4.2 MB"),
                apkUrl = selfObj.optString("apkUrl", ""),
                changelog = selfObj.optString("changelog", "")
            )
        } else null

        val fdObj = root.optJSONObject("freshDrop")
        val freshDrop = if (fdObj != null) {
            FreshDropBanner(
                appId = fdObj.optString("appId", ""),
                badge = fdObj.optString("badge", "Fresh drop • Hikma Foundation"),
                title = fdObj.optString("title", ""),
                subtitle = fdObj.optString("subtitle", ""),
                gradientStart = fdObj.optString("gradientStart", "#1D4ED8"),
                gradientEnd = fdObj.optString("gradientEnd", "#0EA5E9")
            )
        } else null

        val apps = ArrayList<StoreAppItem>()
        val arr = root.optJSONArray("apps")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pList = ArrayList<String>()
                val pArr = o.optJSONArray("platforms")
                if (pArr != null) {
                    for (j in 0 until pArr.length()) pList.add(pArr.getString(j))
                }
                if (pList.isEmpty()) pList.add("Android")
                val idVal = o.optString("id", "app_$i")
                apps.add(
                    StoreAppItem(
                        id = idVal,
                        name = o.optString("name", "Hikmah App"),
                        subtitle = o.optString("subtitle", ""),
                        category = o.optString("category", "Utilities"),
                        developer = o.optString("developer", "Hikma Foundation"),
                        packageName = o.optString("packageName", ""),
                        versionName = o.optString("versionName", "1.0.0"),
                        versionCode = o.optInt("versionCode", 1),
                        sizeLabel = o.optString("sizeLabel", "4 MB"),
                        rating = o.optString("rating", "5.0"),
                        tag = o.optString("tag", ""),
                        accentHex = o.optString("accentHex", "#1E88E5"),
                        iconType = o.optString("iconType", "default"),
                        status = o.optString("status", "coming_soon"),
                        screenshotsFolder = o.optString("screenshotsFolder", idVal),
                        apkUrl = o.optString("apkUrl", ""),
                        whatsNew = o.optString("whatsNew", ""),
                        description = o.optString("description", ""),
                        platforms = pList
                    )
                )
            }
        }
        return StoreCatalog(storeName, updatedAt, selfUpdate, freshDrop, apps)
    }
}

